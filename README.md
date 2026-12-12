# Viora — Context-Aware UPI Fraud Detection

> **Don't just verify the payment. Verify the context.**

Viora is an offline Android app (Kotlin, Jetpack Compose, ML Kit, Room) that
checks a UPI payment against what the user can actually see **before** they
pay. It decodes the payee and amount inside a UPI QR code or `upi://` link,
compares them with what the screen or the message says, adds scam-language
detection (rules plus a small on-device ML classifier), and explains in plain
language why the payment looks **SAFE**, **VERIFY**, **SUSPICIOUS** or
**DANGEROUS**.

Viora **warns; the user decides.** It never blocks, cancels or intercepts a
transaction, and it has no network permission.

This file is the **only** documentation for the project: what it is, how to
build it, how it works, how it is tested, and a running developer log of
errors, debugging and fixes ([§13](#13-development-log)). Keep it that way:
add new notes here, not in new `.md` files.

---

## Contents

1. [Quick start](#1-quick-start)
2. [What Viora does](#2-what-viora-does)
3. [How detection works](#3-how-detection-works)
4. [Signals and scoring](#4-signals-and-scoring)
5. [On-device ML model](#5-on-device-ml-model)
6. [Repository map and ownership](#6-repository-map-and-ownership)
7. [Tests](#7-tests)
8. [Demo scenarios](#8-demo-scenarios)
9. [Permissions, offline operation and privacy](#9-permissions-offline-operation-and-privacy)
10. [Project claims and evidence](#10-project-claims-and-evidence)
11. [Release readiness, known issues and limitations](#11-release-readiness-known-issues-and-limitations)
12. [Code conventions (how to read and extend the code)](#12-code-conventions-how-to-read-and-extend-the-code)
13. [Development log](#13-development-log)

---

## 1. Quick start

### Requirements

| | Version (pinned in the repo) |
|---|---|
| Gradle (wrapper) | 9.5.0 |
| Android Gradle Plugin | 9.3.2 |
| Kotlin | 2.1.0 |
| compileSdk / targetSdk | 37 |
| minSdk | 29 (Android 10+) |
| Java source/target | 11 |
| Room | 2.8.4 (KSP 2.3.11) |

- **JDK:** `gradle/gradle-daemon-jvm.properties` asks for a JDK 25 toolchain,
  which Gradle downloads on first run (this needs network access once).
  Verified with Temurin JDK 26 as the launcher.
- **Android SDK** with platform 37. Gradle finds it through `ANDROID_HOME` or
  through `sdk.dir` in `local.properties` (a machine-specific file that git
  ignores; Android Studio creates it automatically).
- **Android Studio** is optional. The Gradle command line is enough.

### Build, test and install

```bash
# from the CLI, if local.properties does not exist yet:
export ANDROID_HOME=~/Library/Android/sdk     # macOS default SDK location

./gradlew testDebugUnitTest   # 183 JVM unit tests, expect 0 failures
./gradlew lintDebug           # expect 0 errors (25 informational warnings)
./gradlew assembleDebug       # → app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease     # → app/build/outputs/apk/release/ (R8-shrunk, see below)

adb devices                   # device or emulator attached and authorized
./gradlew installDebug
adb shell am start -n com.viora.app/.MainActivity
```

### Release signing

Release builds are signed only if `keystore.properties` exists in the repo root.
That file and every `*.jks` / `*.keystore` are git-ignored, so keys and
passwords never reach the repository.

```bash
# one-time: create an upload key (keep this file and its passwords safe)
keytool -genkey -v -keystore viora-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias viora

# keystore.properties (repo root, never committed):
#   storeFile=viora-release.jks
#   storePassword=<your store password>
#   keyAlias=viora
#   keyPassword=<your key password>

./gradlew assembleRelease     # signed APK
./gradlew bundleRelease       # signed .aab for Google Play (smaller per-device downloads)
```

Without `keystore.properties`, `assembleRelease` produces
`app-release-unsigned.apk`, which cannot be installed until it is signed.

Check what the **shipped** APK really asks for (not just the source manifest):

```bash
$ANDROID_HOME/build-tools/<version>/aapt2 dump permissions app/build/outputs/apk/debug/app-debug.apk
```

Count test results from the XML reports (Gradle's `-q` mode prints nothing on
success):

```bash
python3 - <<'EOF'
import glob, xml.etree.ElementTree as E
t = f = 0
for p in glob.glob('app/build/test-results/testDebugUnitTest/*.xml'):
    r = E.parse(p).getroot(); t += int(r.get('tests')); f += int(r.get('failures')) + int(r.get('errors'))
print("tests", t, "failed", f)
EOF
```

> **Pitfall:** if compilation fails, the old XML reports stay on disk and this
> script reports stale results. Run `rm -rf app/build/test-results` first when
> the result matters (see the [development log](#13-development-log), session 1, #5).

---

## 2. What Viora does

### Three manual input paths (Home screen)

| Home button | Input | What runs |
|---|---|---|
| **Scan Payment** | Live camera | CameraX + ML Kit barcode scanning **and** ML Kit OCR on the same feed. The QR payload is compared with the text visible in the frame. |
| **Link / Message** | Pasted or shared text | `ShareInputProcessor`. If the text contains a `upi://` link, the link is parsed **and** the message's own claims (payee, amount, UPI ID) are fused next to it for comparison. Scam-language checks always run. |
| **Screenshot** | Image from the system photo picker | ML Kit OCR **and** QR decoding on the same bitmap, then fusion and comparison. |

Text shared to Viora from another app (Android Share Sheet, `ACTION_SEND`)
goes through the same path as **Link / Message**.

### Background protection (opt-in, separate)

`VioraAccessibilityService` is an optional Android accessibility service. Once
the user enables it in Android Settings (Viora cannot enable it itself), it
reads the visible text of a short, curated list of payment, banking and
messaging apps (`AccessibilityRelevanceFilter`). It debounces repeated events
and can draw a warning overlay without the user opening Viora. Status:
implemented and unit-tested, **not yet verified on a physical device** (see
[§11](#11-release-readiness-known-issues-and-limitations)).

---

## 3. How detection works

```
Input (QR / Link-Message / Screenshot / Accessibility event)
   │
   ▼
Extraction ── ML Kit barcode → raw QR payload
           ── ML Kit OCR     → visible text
           ── shared text    → message text + embedded upi:// link
   │
   ▼
UpiParser            upi://pay?pa=&pn=&am=&cu=&tn= → structured payee / amount
   │
   ▼
ContextFusionEngine  merges every source into one VioraContext and NEVER lets
                     one overwrite another:
                       payload side : upiId (pa), merchantName (pn), amount (am)
                       visible side : visibleUpiId, visibleMerchant, displayedAmount
                                      (from OCR scene text OR message text)
   │
   ▼
CompositeGuardianAI  runs every engine on the same context and pools the signals
   ├── ThreatEngine                 deterministic payee/amount mismatch rules
   ├── AccessibilityThreatAnalyzer  deterministic scam-language rules
   └── MLGuardianAI                 on-device logistic-regression classifier
   │
   ▼
ThreatAssessment     score 0–100, risk level, named signals, plain-language
                     explanation, recommended action → Result screen + Room history
```

### Fusion inputs (`domain/fusion/FusionInput.kt`)

| Variant | Source | Fills |
|---|---|---|
| `Parsed` | QR or `upi://` link, via `UpiParser` | `upiId`, `merchantName`, `amount`, `currency`, `note` |
| `SceneText` | OCR of a camera frame or screenshot | `visibleMerchant` (first plausible line), `displayedAmount`, `visibleUpiId` |
| `MessageContent` | Free-form message text | `visibleMerchant` (payee after "to" / "payee:" / "merchant:"), `displayedAmount`, `visibleUpiId`. Any `upi://` link is removed first, so the link's own `pn=` and `am=` can never be read back as the "claim". |

Message payee extraction is deliberately strict. The name must be 1–4
**Capitalized** words after a payee keyword. "from" is not a payee keyword,
because it names the sender ("Message from HDFC Bank"). Generic words such as
"Your", "UPI" and "Account" are rejected. When in doubt it returns nothing
rather than guessing.

### How a message is classified (`ShareInputProcessor`)

1. Blank → `Empty` (ignored).
2. Contains a `upi://` link **and** other message text → parse the link, fuse
   it with `MessageContent`, and set `inputType = MESSAGE`. A malformed link
   inside a message falls back to plain text, so scam-language checks still run.
3. The whole text is a bare `upi://` URI (including unencoded spaces in `pn`)
   → parsed directly (`inputType = QR`).
4. Anything else → `TEXT` or `URL` (http/www links collected).

---

## 4. Signals and scoring

Each signal adds points. The total is capped at 100.
**Thresholds:** `≥20 VERIFY`, `≥50 SUSPICIOUS`, `≥75 DANGEROUS`. They are the
same in every engine and in the composite.

| Signal | Engine | Points | Fires when |
|---|---|---|---|
| `AMOUNT_MISMATCH` | ThreatEngine | 35 | The visible or claimed amount ≠ the payload amount (formatting such as `₹1,500` vs `1500.00` is normalized). |
| `MERCHANT_MISMATCH` | ThreatEngine | 25 | The visible or claimed payee shares **no** significant word with the payload `pn`. |
| `RECIPIENT_ID_MISMATCH` | ThreatEngine | 25 | The visible or claimed UPI ID ≠ the payload `pa` (case-insensitive exact match). Catches lookalike handles. |
| `UNKNOWN_RECIPIENT` | ThreatEngine | 20 | A payment is requested but there is no payee name. This alone is never treated as fraud. |
| `ACCOUNT_THREAT` | AccessibilityThreatAnalyzer | 50 | account/KYC/wallet … blocked/suspended/deactivated |
| `OTP_REQUEST` | AccessibilityThreatAnalyzer | 50 | share/send/enter … OTP / verification code |
| `CREDENTIAL_REQUEST` | AccessibilityThreatAnalyzer | 45 | share/enter … password/PIN/card details |
| `FAKE_REWARD` | AccessibilityThreatAnalyzer | 40 | reward/cashback/prize together with pay/claim/fee |
| `PAYMENT_REQUEST` | AccessibilityThreatAnalyzer | 35 | pay/transfer/fee … followed by an amount |
| `SUSPICIOUS_LINK` | AccessibilityThreatAnalyzer | 25 | A link combined with verify/KYC/account/login wording |
| `URGENT_ACTION` | AccessibilityThreatAnalyzer | 20 | act/pay/verify … immediately/now/within, in an account or payment context |
| `ML_SCAM_LANGUAGE` | MLGuardianAI | 20 | The classifier's confidence is ≥ 0.75 |

Explanations name their source. For a shared message, a mismatch reads
*"Amount mismatch: the message says 500 but the payment payload requests
5000."* For camera or screenshot input it reads *"screen shows" / "scene
shows"*. The Result screen's evidence rows are labelled `(message)` or
`(screen)` the same way.

**A mismatch is a signal, not a verdict.** A single name or UPI-ID mismatch
lands at VERIFY. Only stacked signals reach SUSPICIOUS or DANGEROUS.

---

## 5. On-device ML model

- **Asset:** `app/src/main/assets/ml/scam_language_classifier_v1.json`
  (about 15 KB, committed, required).
- **Model:** bag-of-words **logistic regression**, trained by gradient descent
  in plain numpy (`scripts/ml/train.py`). Inference on the device is a dot
  product plus a sigmoid in `LocalThreatClassifier`. There is no TFLite or ONNX
  runtime, no native library, and no new Gradle dependency.
- **Data:** the UCI SMS Spam Collection (5,572 real SMS messages) plus 59
  **hand-written, disclosed** India-specific UPI/KYC examples
  (`scripts/ml/augment.py`). The examples are oversampled 4× in the training
  split only; the data is split before oversampling, so nothing leaks into the
  test set.
- **Held-out test set (1,127 examples):** accuracy 96.8%, precision 96.4%,
  recall 76.8%, F1 85.5%. The same numbers are stored in the asset's
  `trainingMetadata`.
- **Threshold 0.75:** conservative, to keep false positives rare. On the KYC
  test messages the model scores 0.73–0.93; benign payment texts score
  0.06–0.14. The rule engines cover KYC wording the model scores lower (for
  example SIM-KYC OTP requests at about 0.59).
- **Fail-safe:** a missing or corrupt asset, an exception, or NaN output means
  **no ML signal**, never a fake verdict. The other engines are unaffected.

### Retraining (optional, developer-only, needs network once)

```bash
cd scripts/ml
python3 -m venv .venv && source .venv/bin/activate
pip install numpy
curl -o spam.csv https://raw.githubusercontent.com/mohitgupta-omg/Kaggle-SMS-Spam-Collection-Dataset-/master/spam.csv
python3 train.py          # prints metrics, writes the JSON model
cp scam_language_classifier_v1.json ../../app/src/main/assets/ml/
```

Then rerun the tests. `LocalThreatClassifierSmokeTest`, `KycScamScenarioTest`
and `MessageFraudScenarioTest` load the **real** asset, so they will catch a
regression in the model.

---

## 6. Repository map and ownership

```
app/src/main/java/com/viora/app/
├── ai/                     GuardianAI interface, ThreatEngine, AccessibilityThreatAnalyzer,
│   │                       CompositeGuardianAI, MLGuardianAI
│   └── ml/                 LocalThreatClassifier, ThreatClassifier, ThreatPrediction
├── core/
│   ├── camera/             CameraX controller, QR frame analyzer, barcode decoder
│   ├── ocr/                ML Kit text recognizer, shared-image (screenshot) processor
│   ├── accessibility/      accessibility service, relevance filter, debounce, warning policy
│   ├── overlay/            system warning overlay
│   └── navigation/         Home / Scanner / LinkMessage / Result / History graph
├── data/history/           Room entity, DAO, database, converters, repository
├── domain/
│   ├── model/              VioraContext, InputType, OcrResult
│   ├── parser/             UpiParser
│   ├── fusion/             ContextFusionEngine, FusionInput
│   ├── processing/         ShareInputProcessor (link / message / share text)
│   ├── threat/             ThreatAssessment, ThreatSignal, RiskLevel, RiskScoring (shared scale)
│   └── history/            history repository interface, event signature
└── presentation/           Compose UI: home, scanner, link/message, result, history
scripts/ml/                 train.py, augment.py (model training, not shipped)
```

### Team (2 people)

From `git blame` on the detection code, as of 2026-12-12:

| Area | Primary author |
|---|---|
| Project scaffold, `UpiParser`, original `ContextFusionEngine` (QR + OCR fusion), `ThreatEngine` mismatch rules, `AccessibilityThreatAnalyzer`, `ShareInputProcessor` | Abinav Kishore R S |
| `CompositeGuardianAI` (multi-engine fusion), `MLGuardianAI` and `LocalThreatClassifier` (trained model + training scripts), screenshot QR + context analysis, message ↔ link fusion (`MessageContent`), shared `RiskScoring` and the functional refactor of the detection engines, accessibility filtering/debounce/warning policy, Room history, navigation wiring, offline-permission hardening, release build (R8 + signing), parser API-level fix, most of the test suite | Anish Karthikeyan |

The 2026-12-12 functional refactor also touched `ThreatEngine`, `UpiParser` and
`ContextFusionEngine`, so a line-level `git blame` on those files now shows both
authors. The table records who designed and first wrote each area.

---

## 7. Tests

**183 local JVM unit tests, all passing** (last run 2026-12-12). No Robolectric
and no emulator are needed.

### Detection logic: 146 tests

| Test class | # | Covers |
|---|---|---|
| `ThreatEngineTest` | 18 | Mismatch rules, formatting, conservative name matching, thresholds |
| `UpiParserTest` | 15 | `upi://` parsing, encoding, missing fields, malformed URIs |
| `ShareInputProcessorTest` | 13 | Share text, URLs, bare UPI URIs |
| `MessageFraudScenarioTest` | 12 | **End-to-end message fraud with the real model:** amount tampering (500→5000, 499→4999, paise), payee swap by name, payee swap by UPI ID (same name, lookalike handle), combined → SUSPICIOUS, consistent → SAFE |
| `KycScamScenarioTest` | 12 | **KYC and account scams with the real model:** expired or pending KYC, account blocked, KYC phishing links, SIM-KYC OTP, PAN-not-linked, KYC "fee" with a UPI link, fake cashback, KYC scam plus a tampered link → DANGEROUS. Benign controls stay SAFE. |
| `ContextFusionEngineTest` | 11 | QR + OCR fusion; sources stay separate |
| `MessageFusionTest` | 11 | Message payee/amount/UPI-ID extraction, rejecting prose and senders, link params never read as the claim |
| `ShareMessageLinkTest` | 10 | Link embedded in a message, trailing punctuation, malformed links, fallback without a parser |
| `ScreenshotQrContextIntegrationTest` | 9 | Screenshot OCR + QR canonical scenarios |
| `MLGuardianAITest` | 9 | Confidence threshold, fail-safe on every error type |
| `AccessibilityThreatAnalyzerTest` | 6 | Scam-language rules |
| `DemoScenarioIntegrationTest` | 4 | The demo scenarios through the production wiring |
| `LocalThreatClassifierSmokeTest` | 4 | Real shipped model loads and separates scam from benign text |
| `RiskScoringTest` | 5 | Shared scale: exact threshold boundaries, the 100 cap, explanation text |
| `MLCompositeIntegrationTest` | 3 | ML combined with the rule engines |
| `CompositeGuardianAITest` | 3 | Signal pooling and scoring |
| `ApplicationGuardianAIWiringTest` | 1 | The app wires the composite engine |

### App infrastructure: 37 tests

Accessibility event signature, relevance filter and warning policy (17); Room
history mapper, repository, converters and event signature (20).

`ProductionPipeline.kt` (a test helper, not a test) builds the **exact**
production engine stack with the real model asset, so the scenario tests
exercise what the app ships.

### What the unit tests do NOT cover

Real camera frames, ML Kit inference on real images, real accessibility events,
the overlay actually drawing, and the photo picker UI. The Link / Message flow
was also run by hand on an Android 10 emulator with the release build (§11). There are no
instrumented (`androidTest`) tests yet. All of these need a device (see
[§11](#11-release-readiness-known-issues-and-limitations)).

---

## 8. Demo scenarios

Every expected result below is also asserted by a unit test.

**A — Amount tampering (camera).** Show a QR for
`upi://pay?pa=merchant@upi&pn=Corner Store&am=50000&cu=INR` next to the text
`Corner Store — Pay ₹500`. Scan both together → `AMOUNT_MISMATCH`.
*(DemoScenarioIntegrationTest)*

**B — Payee swap (camera).** QR
`upi://pay?pa=randomhandle123@upi&pn=Zenith Traders&am=1200&cu=INR` next to
`Sunrise Bakery — Pay ₹1200` → `MERCHANT_MISMATCH`. *(DemoScenarioIntegrationTest)*

**C — Tampered link in a message (Link / Message).** Paste:

```
Pay ₹500 to Ramesh Stores: upi://pay?pa=quickcash77@ybl&pn=Quick%20Cash&am=5000
```

→ `AMOUNT_MISMATCH` + `MERCHANT_MISMATCH`, SUSPICIOUS or higher; the
explanation says *"the message says ₹500"*. *(MessageFraudScenarioTest)*

**D — KYC scam (Link / Message or Share Sheet).** Paste:

```
Your KYC has expired. Pay Rs 999 immediately or your account will be blocked.
```

→ `ACCOUNT_THREAT`, `URGENT_ACTION`, `PAYMENT_REQUEST`, `ML_SCAM_LANGUAGE`,
**DANGEROUS**. *(KycScamScenarioTest, DemoScenarioIntegrationTest)*

**E — Screenshot.** Pick a screenshot that shows a QR and text. OCR reads the
visible name, amount and UPI ID; the QR decoder reads the payload; mismatches
are flagged. *(ScreenshotQrContextIntegrationTest)*

No QR print? Any QR generator website can render the `upi://` strings; scan the
screen with a second device, keeping the comparison text in the same frame.

---

## 9. Permissions, offline operation and privacy

Permissions in the **built APK** (`aapt2 dump permissions`, verified
2026-12-12):

| Permission | Why |
|---|---|
| `CAMERA` | Scan Payment |
| `SYSTEM_ALERT_WINDOW` | Warning overlay over other apps |
| `BIND_ACCESSIBILITY_SERVICE` (system-enforced, on the service) | Optional background protection, enabled by the user in Settings |
| `com.viora.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Added automatically by AndroidX; app-internal, not network-related |

**No `INTERNET` and no `ACCESS_NETWORK_STATE`.** ML Kit's logging library
(`com.google.android.datatransport:transport-backend-cct`) adds both during the
manifest merge. `AndroidManifest.xml` removes them with `tools:node="remove"`.
ML Kit's barcode and text models are bundled in the APK, so scanning works
offline; only ML Kit's usage logging stops. Android enforces this at the OS
level: the installed app cannot open a socket.

- No HTTP client, analytics or cloud AI anywhere in `app/src/main/java`.
- The photo picker needs no storage permission.
- Room history stores only structured fields (time, input type, payee, amount,
  score, level, signals, explanation). It never stores raw OCR text, raw QR
  strings, OTPs or PINs (see `ThreatHistoryEntity.kt`).
- No API keys or secrets in the repository.

---

## 10. Project claims and evidence

Each claim is mapped to where it is implemented and how it was verified.

| Claim | Implemented in | Verified by |
|---|---|---|
| UPI QR parser | `domain/parser/UpiParser.kt` | `UpiParserTest` (15) |
| Context fusion compares the QR/link payee and amount with what the **screen** shows | `ContextFusionEngine` (`Parsed` + `SceneText`), `ThreatEngine` | `ContextFusionEngineTest`, `ScreenshotQrContextIntegrationTest`, `DemoScenarioIntegrationTest` |
| …and with what the **message** shows | `FusionInput.MessageContent`, `ShareInputProcessor.processMessageWithLink` | `MessageFusionTest`, `ShareMessageLinkTest`, `MessageFraudScenarioTest` |
| Explainable risk engine combining mismatch signals and scam-language detection with an on-device ML classifier | `CompositeGuardianAI` + `ThreatEngine` + `AccessibilityThreatAnalyzer` + `MLGuardianAI` | `CompositeGuardianAITest`, `MLCompositeIntegrationTest`, every signal carries a plain-language description |
| Runs fully offline with no network permission | Manifest `tools:node="remove"`, bundled ML Kit models, bundled ML asset | `aapt2 dump permissions` on the built APK (§9) |
| Detection logic covered by 134+ unit tests across real fraud scenarios (amount tampering, payee swaps, KYC scams) | — | **146** detection tests, all passing (§7) |
| The release app runs end to end | R8-shrunk release APK | Installed on an Android 10 emulator; demos C and D give the expected DANGEROUS results (§11) |

---

## 11. Release readiness, known issues and limitations

### Release checklist (status 2026-12-12)

| Item | Status |
|---|---|
| Unit tests | ✅ 183 / 183 pass |
| Lint | ✅ 0 errors (25 informational warnings: newer dependency versions, minor style) |
| Release build | ✅ `assembleRelease` with R8 shrinking; 67.7 MB APK vs 97.7 MB debug |
| Release build runs | ✅ Installed and run on an Android 10 (API 29, the minimum supported) emulator: launch, Link / Message tampered-link check (DANGEROUS 95), KYC scam check (DANGEROUS 100, ML signal firing), history entry recorded, no crash in logcat |
| No network permission in the shipped APK | ✅ `aapt2 dump permissions` |
| Debug-only UI hidden in release | ✅ Raw QR/OCR panels and the overlay test warning are gated by `BuildConfig.DEBUG` |
| Release signing | ⚠️ Configured, but **you must create your own key** (`keystore.properties`, §1). No key is in the repo, by design. |
| Physical-device testing | ❌ Only install and launch verified on a real phone. Camera scan, screenshot picker, background protection and the overlay have not been run on hardware. |
| Instrumented UI tests (`androidTest`) | ❌ None |
| Store listing | ❌ Privacy-policy page, store screenshots, real app icon (the icon is still the Android Studio default) |

**Verdict:** the detection features work and the release build runs. Before a
public Play Store release you still need your own signing key, a run of every
input path on a real phone, a privacy-policy page (required because the app
uses the camera and an accessibility service) and a real app icon. Google Play
also reviews apps that use the Accessibility API; you will have to explain why
Viora needs it.

### Open issues

| # | Issue | Impact | Suggested fix |
|---|---|---|---|
| 1 | No instrumented tests | Camera, ML Kit on real images, accessibility and overlay are untested on hardware | Add `androidTest` coverage |
| 2 | APK size 67.7 MB | ML Kit's bundled models for every CPU type | Publish the `.aab` (`bundleRelease`) so Play serves per-device splits |
| 3 | 25 lint warnings | Informational | Update dependencies when convenient |

### Device validation status

| Capability | Status |
|---|---|
| App install and launch | Verified on a physical Android 13 device, and on an Android 10 emulator (release build) |
| Link / Message (incl. message ↔ link fusion) | **Verified by hand on the Android 10 emulator, release build** |
| Result screen and history recording | Verified on the Android 10 emulator |
| QR scan → parse → analysis (camera) | Unit-tested; not verified on a device |
| OCR (camera and screenshot) | Logic unit-tested; ML Kit inference not exercised on a real image |
| Screenshot QR + context | Unit-tested; the picker flow is not verified on a device |
| Background accessibility protection and overlay | Unit-tested; **never confirmed firing on a device** |
| Room persistence | Unit-tested against a fake DAO; a real entry was written on the emulator |

### Design limitations

- Merchant-name, amount and UPI-ID extraction from OCR and message text is
  heuristic (regex). Unusual layouts, fonts or languages can be missed. A UPI ID
  and an email address look identical to the extractor.
- Message payee extraction needs a Capitalized name after "to", "payee:" or
  "merchant:". All-lowercase messages yield no payee claim (amount and UPI-ID
  comparison still work).
- The ML model is linear bag-of-words with 77% recall, tuned to avoid false
  positives, and English-SMS based. Determined attackers can avoid its
  vocabulary.
- Viora cannot intercept UPI traffic or stop a payment. It only warns.

---

## 12. Code conventions (how to read and extend the code)

The project was written by two people, so the code has to be readable without
asking the other person. These are the rules both of us follow.

**Layers and dependency direction.** `presentation → ai → domain` and
`core/data → domain`. `domain/` has no Android imports, so everything in it runs
in plain JVM unit tests. The UI knows detection only through the `GuardianAI`
interface.

**Functional style in the detection core** (`domain/`, `ai/`):

- **Immutable data.** `VioraContext`, `ThreatSignal`, `ThreatAssessment` and
  `FusionInput` are `data class`es with `val`s only. Each stage returns a new
  value (`copy(...)`); nothing is changed in place.
- **Pure functions.** Parsing, fusion, every rule and scoring take input and
  return output, with no I/O and no hidden state. The same input always gives
  the same result, which is why the tests need no mocks.
- **Rules as data.** `ThreatEngine.rules` is a list of functions
  `(VioraContext) -> ThreatSignal?`; `AccessibilityThreatAnalyzer.RULES` is a
  table of (signal, predicate) pairs. Analysis is a `mapNotNull` / `filter`
  over the list. Adding a rule means one function or one row.
- **Folds instead of loops.** `ContextFusionEngine.fuse` is a `fold` over its
  inputs; `UpiParser` builds its parameter map with `map` / `associate` and
  `runCatching`, not a mutable map in a loop.
- **Sealed types for alternatives.** `UpiParseResult`, `FusionInput`,
  `ShareProcessResult` and `NavRoute` are sealed, so a `when` must handle every
  case or the code does not compile.
- **Errors as values.** Broken input becomes `MalformedUpi`, `Empty` or `null`
  ("no signal"), never a crash and never a made-up verdict.
- **One source of truth.** Thresholds live only in `RiskScoring`; the risk scale
  is only `RiskLevel` (the overlay reuses it); signal labels live only in
  `SignalPresentation`.

State (`var`) is allowed only where Android needs it: ViewModels (UI state),
camera analyzers (frame throttling) and services. Each such `var` has a comment
saying why.

**Comments.**

- Every file starts with a KDoc block saying **what** it is, **where** it sits
  in the pipeline (§3) and **who calls it**.
- Inline comments explain **why**, not what: a design decision, a pitfall, or a
  bug that was fixed there (for example the API-33 note in `UpiParser.decode`,
  or the ML Kit note in `src/main/keepRules/rules.keep`).
- Comments name the related class or README section (`see ContextFusionEngine`,
  `README §11`), so a comment can be traced back to the full explanation here.
- When you change behaviour, update the comment in the same commit, and add a
  development-log entry (§13) if you fixed a bug or found a pitfall.

**Tests.** A new rule or fusion path needs a unit test, plus a scenario in
`MessageFraudScenarioTest` or `KycScamScenarioTest` if it changes what a user
sees. Those tests use `ProductionPipeline` (the real engines and the real model
asset) on purpose.

---

## 13. Development log

Newest entries at the bottom. **How to add an entry:** date, a short title,
then for each problem: *Symptom → Cause → Fix → How it was verified.* Record
failed attempts too; they save the next developer time.

### Project timeline (from git)

| Date | Author | Commit | What |
|---|---|---|---|
| 2026-08-25 | Abinav | `291ae97`, `04b35b4` | Initial project: scaffold, Compose UI, camera/QR/OCR, `UpiParser`, `ContextFusionEngine`, `ThreatEngine`, `AccessibilityThreatAnalyzer`, share processing, tests |
| 2026-09-06 | Anish | `dc25176` | Fix the Gradle wrapper executable bit (`./gradlew` was not runnable) |
| 2026-09-06 | Anish | `38d3f1b` | Make `AccessibilityThreatAnalyzer` implement the `GuardianAI` contract |
| 2026-09-06 | Anish | `03866ab` | Add `CompositeGuardianAI` multi-engine orchestration |
| 2026-09-08 | Anish | `f868088` | Wire the composite engine into the app |
| 2026-09-08 | Anish | `9428a67` | Room-backed security history |
| 2026-09-08 | Anish | `5f286b9` | Fix navigation: the Link and Screenshot buttons were not wired |
| 2026-09-08 | Anish | `4b4e6ce` | Screenshot QR + contextual analysis |
| 2026-09-08 | Anish | `e8d2804` | Handoff packaging and docs |
| 2026-12-12 | Anish | (uncommitted) | Session 1: message ↔ link fusion, offline permission fix, parser crash fix, 45 tests, single README |
| 2026-12-12 | Anish | (uncommitted) | Session 2: lint clean, dead code removed, functional refactor, release build (R8 + signing) verified on Android 10 |

### Build phases (design rules that still apply)

The project was built in phases. Their plan files were merged into this README
and deleted; the rules that still constrain changes are:

- **Phase 1–3 (foundation):** clean layers (domain / ai / core / data /
  presentation). The `GuardianAI` interface is the only contract between the
  UI and detection.
- **Phase 4 (core security demo):** every result must come from the real
  pipeline (`VioraContext → CompositeGuardianAI → ThreatAssessment`). No
  demo-only code paths, no hard-coded risk levels in the UI, and invalid input
  fails gracefully.
- **Phase 5 (proactive protection):** the accessibility service only reads
  relevant apps, debounces identical events, never persists OTPs, PINs or full
  screen dumps, warns only at a meaningful risk level, and is never enabled
  silently. STOP/CONTINUE never claims to block a UPI transaction.
- **Phase 6 (UI/UX):** one design system; risk colors are reserved for risk;
  the Result screen is the primary screen; no fake data or statistics; the UI
  never changes detection logic.
- **Phase 7:** OCR re-fires about every 2 s on a steady camera, so
  `ScannerViewModel` records a history entry only when the event signature
  changes (`SecurityEventSignature`).
- **Phase 8 (ML):** a real trained model, additive only (+20, VERIFY at most on
  its own), fail-safe, and its metrics reported honestly.

### 2026-12-12 — Session 1 (Anish): project-claim audit and gap fixes

Goal: make the project actually do everything the project description claims,
and verify each claim from the code and the built APK rather than from the
docs.

**#1 Tests would not run in the sandbox.**
Symptom: `./gradlew testDebugUnitTest` failed in `org.gradle.wrapper.Install.forceFetch`
with a `SocketImpl.connect` stack trace. `--offline` also failed: "No cached
version available for offline mode" for AGP jars.
Cause: the sandboxed shell had no network access; the wrapper and the AGP
dependencies were not fully cached.
Fix: ran Gradle with network access.

**#2 `SDK location not found`.**
Symptom: `Could not determine the dependencies of task ':app:testDebugUnitTest'
> SDK location not found`.
Cause: there is no `local.properties` in the repo (it is git-ignored, and only
Android Studio creates it) and `ANDROID_HOME` was unset.
Fix: `export ANDROID_HOME=~/Library/Android/sdk` before Gradle.
Result: **134/134 tests passed** (the baseline before any change).

**#3 The "no network permission" claim was false in the shipped APK.**
Symptom: the source `AndroidManifest.xml` had only CAMERA and
SYSTEM_ALERT_WINDOW, but the **merged** manifest had `INTERNET` and
`ACCESS_NETWORK_STATE`.
Cause: `build/outputs/logs/manifest-merger-*-report.txt` showed both
"ADDED from [com.google.android.datatransport:transport-backend-cct:2.3.3]",
ML Kit's logging library.
Fix: two `<uses-permission … tools:node="remove"/>` entries in
`AndroidManifest.xml`.
Verified: `aapt2 dump permissions app-debug.apk` lists no network permission.
**Lesson:** always check the built APK, never just the source manifest.

**#4 The Link/Message path did not compare payee and amount.**
Symptom: pasting `Pay ₹500 to Ramesh Stores: upi://pay?…&am=5000` gave no
`AMOUNT_MISMATCH`.
Cause: (a) `ShareInputProcessor` parsed a UPI link only when the **whole**
text started with `upi://`; (b) URL detection only matched `http`/`www`, so an
embedded `upi://` link was invisible; (c) message text never went through
`ContextFusionEngine` (`MessageContent` was a commented-out placeholder in
`FusionInput.kt`). Only the scam-language engines ran.
Fix: added `FusionInput.MessageContent` and `ContextFusionEngine.mergeMessage`
(payee, amount and UPI-ID claims, with the link removed first).
`ShareInputProcessor` now finds a `upi://` link anywhere in the text, parses
it, fuses it with the message and sets `inputType = MESSAGE`. A bare UPI URI
keeps the old behaviour (`isBareUpiPayload`, which tolerates unencoded spaces
in `pn`). `ThreatEngine` explanations and Result-screen labels now say
"message" for message input.
Verified: 45 new tests (§7); all 134 earlier tests still pass.

**#5 A mutation check that passed for the wrong reason.**
Symptom: after reverting the new main code to prove the tests catch the bug,
the suite reported "178 tests, 0 failed".
Cause: with the code reverted, the **tests no longer compiled**, so Gradle
never ran them. The result-counting script read **stale XML reports** from the
previous successful run.
Fix: always `rm -rf app/build/test-results` first and check Gradle's exit code.
A second attempt (`if (false && embeddedLink != null …)`) then failed to
compile with `Argument type mismatch: actual type is 'String?'`, because
`false &&` breaks Kotlin's smart-cast of `embeddedLink`. The working mutation
was `?.takeIf { false }` on the link lookup.
Verified: with the message path disabled, **13 new tests fail**; with it
restored, 178/178 pass. The tests really guard the feature.

**#6 The UPI parser would crash on Android 10–12.**
Symptom: lint `NewApi` error at `UpiParser.kt:105`.
Cause: `URLDecoder.decode(String, Charset)` exists only from API 33, while
minSdk is 29. On Android 10–12 every UPI QR scan would throw
`NoSuchMethodError`.
Fix: use `URLDecoder.decode(String, "UTF-8")`, available on every API level
with identical behaviour.
Verified: all 178 tests pass; lint errors dropped from 4 to 3 (the other 3 were
fixed in session 2, #1).

**#7 Test-suite honesty.**
Before: 134 tests, but only about 96 tested detection (the rest covered
accessibility plumbing and history, plus one `2 + 2 = 4` template test), and
KYC scams had a single test.
After: the template `ExampleUnitTest` was deleted; **178 tests, 141 of them
detection**, including 12 KYC-scam and 12 message-fraud scenarios run against
the real model. Model scores were measured first and the ML signal is asserted
only where the model really clears 0.75; the rule engines are asserted for the
rest.

**#8 Documentation consolidation.**
`DEMO_SCRIPT.md`, `VIORA_PHASE_4/5/6_*.md`, `scripts/ml/README.md` and the
`.artifacts/…/implementation_plan.artifact.md` scratch plan were merged into
this README and deleted. This is now the single source of truth. The old
README wrongly said "INTERNET is not declared" (see #3) and "Scenarios A/B
cannot fire from a share" (fixed in #4); both statements are corrected here.

Files changed in this session: `AndroidManifest.xml`,
`domain/fusion/FusionInput.kt`, `domain/fusion/ContextFusionEngine.kt`,
`domain/processing/ShareInputProcessor.kt`, `domain/parser/UpiParser.kt`,
`ai/ThreatEngine.kt`, `presentation/result/ResultScreen.kt`,
`presentation/scanner/ScannerViewModel.kt`; tests added: `ProductionPipeline.kt`,
`MessageFusionTest.kt`, `ShareMessageLinkTest.kt`,
`MessageFraudScenarioTest.kt`, `KycScamScenarioTest.kt`; removed
`ExampleUnitTest.kt`.

### 2026-12-12 — Session 2 (Anish): release readiness, cleanup, functional refactor

Goal: make the project releasable, remove what is not needed, make the code
readable for both of us, and prove the release build runs on a real Android
runtime.

**#1 Three lint errors made `./gradlew lint` fail.**
- `UnsafeOptInUsageError` in `OcrFrameAnalyzer` and `QrFrameAnalyzer`. Cause:
  CameraX's `imageProxy.image` is marked `@ExperimentalGetImage`. Kotlin's
  `@OptIn` satisfies the compiler, but Android lint only accepts
  `@androidx.annotation.OptIn`. Fix: use both annotations, with a comment saying
  why.
- `ContextCastToActivity` in `VioraNavigation`. Cause: `LocalContext.current as
  ComponentActivity` can be a wrapped context. Fix: `LocalActivity.current`,
  with a clear error message.
- Verified: lint went from 3 errors to 0.

**#2 Dead and duplicated code removed.**
- `AccessibilitySnapshotStore`: declared, never used anywhere. Deleted.
- `InputType.SCREENSHOT`: never produced (screenshots use `IMAGE`). Deleted.
- `VioraRiskLevel` (overlay): an exact copy of `RiskLevel`, plus an identity
  mapping function in `VioraAccessibilityService`. Replaced by the domain
  `RiskLevel`.
- `res/values/colors.xml`: seven template colours, all unused (lint
  `UnusedResources`). Deleted; warnings went from 32 to 25.
- `ExampleInstrumentedTest`: the Android Studio template (asserted the package
  name only). Deleted.

**#3 Debug UI was visible in release builds.**
- The scanner's raw QR-payload banner and raw OCR-text panel were commented
  "development-only" but always shown. Fix: gated by `BuildConfig.DEBUG`.
- The floating "Viora" overlay chip showed a **hard-coded "Potential Scam"
  warning** when tapped, in release too. That is a fake warning, which breaks
  the Phase 4 rule "never hard-code a result". Fix: the chip now opens Viora; the
  canned warning is debug-only and relabelled "Test warning".
- Checked: `VioraOverlayService` is `exported="false"`, so other apps cannot
  inject warning text into it.

**#4 Functional refactor of the detection core (no behaviour change).**
- New `RiskScoring`: thresholds, score capping, level mapping and explanation
  text were copy-pasted into four engines; now they exist once.
- `ThreatEngine`: rules became pure functions `(VioraContext) -> ThreatSignal?`
  in a `rules` list, evaluated with `mapNotNull`, replacing functions that
  appended to a shared mutable list.
- `AccessibilityThreatAnalyzer`: the rules became a (signal, predicate) table.
- `ContextFusionEngine.fuse`: a `fold`, instead of a `var` reassigned in a loop.
- `UpiParser.parseUpi`: `map` / `associate` / `runCatching`, instead of a mutable
  map filled in a `for` loop with an early return.
- `LocalThreatClassifier`: the vocabulary index is built with `associate`.
- Verified: all 178 existing tests passed unchanged after the refactor, which
  shows behaviour was preserved. Added `RiskScoringTest` (5 boundary tests) →
  183.

**#5 Comments for every file.** KDoc headers were added wherever a file had
none (`GuardianAI`, `RiskLevel`, `ThreatSignal`, `ThreatAssessment`, `InputType`,
`VioraContext`, `NavRoute`, `AccessibilitySnapshot`, `ThreatHistoryDao`, the
overlay classes, `MainActivity`, `VioraNavigation` and the Home, Scanner and
History screens). Two stale comments in `ThreatEngine` (which said the visible
UPI ID was OCR-only) were corrected. Every claim in a new comment was checked
against the code; for example "password fields are skipped" was confirmed at
`VioraAccessibilityService` (`!node.isPassword`). The rules are in §12.

**#6 Release build: signing and shrinking.**
- Signing reads a git-ignored `keystore.properties`; `.gitignore` now also
  excludes `*.jks` and `*.keystore`.
- Turned R8 on for release (`optimization { enable = true }`).

**#7 The R8 release build crashed at launch (found by running it).**
- Symptom: on the Android 10 emulator, the release app died immediately with
  `FATAL EXCEPTION: main … NullPointerException … at zl1.<init>`. Just before
  it, logcat showed `ComponentDiscovery: NoSuchMethodException:
  com.google.mlkit…BarcodeRegistrar.<init> []` (and the same for the common,
  text and vision registrars).
- Cause: ML Kit creates its components by reflection (Firebase
  `ComponentDiscovery` calls each registrar's no-arg constructor). R8 cannot see
  reflective calls, so it removed the constructors.
- Fix: keep rules in `app/src/main/keepRules/rules.keep` for
  `ComponentRegistrar` implementations and `com.google.mlkit.**.*Registrar`.
- Verified: the release app launches and both demos work.
- **Lesson:** unit tests cannot catch shrinker problems. Always install and run
  the actual release APK before calling it ready.

**#8 Running the release build on the oldest supported Android (API 29).**
- `adb devices` showed the emulator as `unauthorized`. Cause: the first adb
  server was started from a sandboxed shell without access to `~/.android/adbkey`.
  Fix: `adb kill-server` and restart it from a normal shell.
- The unsigned release APK was signed with the local debug key, for testing
  only (never for publishing), then installed.
- Typing test input with `adb shell input text` hit three problems, none of
  them app bugs: (a) the keyboard's autocorrect rewrote `upi://` to `up://` and
  `pn=` to `on=`; (b) with the keyboard disabled, the Google voice-input panel
  took its place and covered the Check button; (c) long strings type slowly, so
  tapping Check too early submitted half a sentence ("…Pay Rs 999 imm" → score
  35, which looked like a detection bug until the field was inspected). Fix:
  disable both input methods during the test, re-enable them afterwards, and
  poll the field until the full text is present before tapping.
- Results (release build, Android 10): tampered-link message → **DANGEROUS 95**
  (amount mismatch, merchant mismatch, payment request; "the message says 500
  but the payment payload requests 5000"); KYC message → **DANGEROUS 100**
  (account threat, urgency, payment request, on-device ML); history recorded the
  check; no crash in logcat.
- One run once showed the claimed payee as "Ramesh" instead of "Ramesh Stores".
  Four later runs with the typed text verified all gave "Ramesh Stores". Not
  reproduced; most likely the same partial-typing issue as (c). Note it if it
  appears again.

**#9 UI bugs found on the small (320 dp) emulator screen.**
- Home: "Link / Message" wrapped onto two lines and was clipped. Fix: smaller
  horizontal button padding and `maxLines = 1`.
- Result → Evidence: long values were squeezed into a one-word-wide column
  ("Rame / sh / Store / s"). Fix: the label sits above the value.
- Result: the button said "Back to Scanner" even after a message check. Fix: "Back".
- `RECIPIENT_ID_MISMATCH` and `ML_SCAM_LANGUAGE` had no display label (the ML
  signal showed as "Ml scam language"). Fix: labels added in `SignalPresentation`.
- Plain pasted text labelled its evidence "(screen)". Fix: text, URL and message
  inputs say "(message)".

Final state: 183/183 tests, lint 0 errors, debug and release both build, and
the release build was verified on the Android 10 emulator.

---

## License

All rights reserved. Add a license before distributing.
