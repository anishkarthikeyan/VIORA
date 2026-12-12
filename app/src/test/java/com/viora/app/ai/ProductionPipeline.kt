package com.viora.app.ai

import com.viora.app.ai.ml.LocalThreatClassifier
import com.viora.app.ai.ml.ThreatClassifier
import com.viora.app.ai.ml.ThreatPrediction
import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.parser.UpiParser
import com.viora.app.domain.processing.ShareInputProcessor
import com.viora.app.domain.processing.ShareProcessResult
import com.viora.app.domain.threat.ThreatAssessment
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Test support: the EXACT engine wiring ScannerViewModelFactory ships —
 * ThreatEngine + AccessibilityThreatAnalyzer + MLGuardianAI — with the REAL
 * trained model asset loaded from disk (no fakes, no Android Context).
 */
internal object ProductionPipeline {

    private val realClassifier: ThreatClassifier by lazy {
        val model = LocalThreatClassifier.parseModel(
            File("src/main/assets/ml/scam_language_classifier_v1.json").readText()
        )
        object : ThreatClassifier {
            override fun predict(text: String): ThreatPrediction? =
                LocalThreatClassifier.predictWithModel(model, text)
        }
    }

    val guardian: GuardianAI by lazy {
        CompositeGuardianAI(ThreatEngine(), AccessibilityThreatAnalyzer(), MLGuardianAI(realClassifier))
    }

    private val shareProcessor = ShareInputProcessor(UpiParser())

    fun analyze(context: VioraContext): ThreatAssessment =
        runBlocking { guardian.analyze(context, ThreatAssessment.neutral()) }

    /** Link/Message screen path: text → ShareInputProcessor → full engine stack. */
    fun analyzeMessage(text: String): Pair<VioraContext, ThreatAssessment> {
        val result = shareProcessor.process(text)
        check(result is ShareProcessResult.Valid) { "message was rejected as Empty: $text" }
        return result.context to analyze(result.context)
    }
}

internal fun ThreatAssessment.ids(): List<String> = signals.map { it.id }
