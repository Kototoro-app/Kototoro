package org.skepsun.kototoro.reader.ui.config

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderOcrEngine
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.core.prefs.ReaderTranslationPipelineMode
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import kotlin.time.Duration.Companion.seconds

/**
 * Live delivery of the continuous-horizontal reading direction.
 *
 * The horizontal scene reader takes its [org.skepsun.kototoro.reader.core.SceneReadingDirection]
 * from [ReaderSettings] collected out of [ReaderSettings.Producer]. The producer only re-publishes
 * when the changed AppSettings key is in its observed key set: a key missing there means the
 * direction switch flips in the options sheet (the sheet state is updated directly) while the
 * reader keeps the direction captured when the producer started — the user-visible
 * "从右向左阅读 开了不生效" symptom.
 *
 * This test drives the real toggle path: the preference change listener fires with the direction
 * key while the producer is active (the reader screen is open and collecting), which is exactly
 * how the switch behaves when the user flips it mid-reading.
 *
 * The barrier step (firing an observed key first) is load-bearing: it waits until the producer's
 * own initial republication has been processed, so the direction flip afterwards can only reach
 * the reader settings through the direction key itself — not by racing the initial republication
 * into re-reading the already-flipped preference.
 */
class ReaderSettingsProducerDirectionTest {

    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val listenerSlot = slot<SharedPreferences.OnSharedPreferenceChangeListener>()
    private lateinit var listenerRegistered: CompletableDeferred<Unit>
    private lateinit var initialRepublicationProcessed: CompletableDeferred<Unit>
    private var isReversedPref = false
    private var isOptimizationPref = false

    private val producerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getString(any()) } returns ""
        every { context.getString(any(), any()) } returns ""
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }
        every { preferences.contains(any()) } returns false
        every { preferences.getBoolean(any(), any()) } answers {
            when (firstArg<String>()) {
                AppSettings.KEY_READER_CONTINUOUS_HORIZONTAL_REVERSED -> isReversedPref
                AppSettings.KEY_READER_OPTIMIZE -> isOptimizationPref
                else -> secondArg()
            }
        }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        every { preferences.getLong(any(), any()) } answers { secondArg() }
        every { preferences.getFloat(any(), any()) } answers { secondArg() }
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getStringSet(any(), any()) } answers {
            secondArg<Set<String>?>()?.toMutableSet()
        }
        every { preferences.edit() } returns editor

        listenerRegistered = CompletableDeferred()
        every { preferences.registerOnSharedPreferenceChangeListener(capture(listenerSlot)) } answers {
            listenerRegistered.complete(Unit)
        }
        every { preferences.unregisterOnSharedPreferenceChangeListener(any()) } returns Unit

        mockkStatic("org.skepsun.kototoro.core.util.ext.CoroutinesKt")
        every { processLifecycleScope } returns producerScope
    }

    @AfterEach
    fun tearDown() {
        producerScope.cancel()
        unmockkStatic("org.skepsun.kototoro.core.util.ext.CoroutinesKt")
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `model and OCR quality update the open reader independently`() = runBlocking<Unit> {
        val repository = mockk<ContentDataRepository> {
            every { observeColorFilter(any()) } returns flowOf(null)
        }
        val producer = ReaderSettings.Producer(flowOf(1L), AppSettings(context), repository)
        val keepAlive = launch { producer.collect {} }
        try {
            withTimeout(5.seconds) {
                listenerRegistered.await()
                isOptimizationPref = true
                listenerSlot.captured.onSharedPreferenceChanged(preferences, AppSettings.KEY_READER_OPTIMIZE)
                producer.first { it.isReaderOptimizationEnabled }

                val modelKey = AppSettings.KEY_READER_TRANSLATION_ONNX_MODEL_ID
                every { preferences.getString(modelKey, any()) } returns "nllb_rtranslator_2_0_0"
                listenerSlot.captured.onSharedPreferenceChanged(preferences, modelKey)
                val selected = producer.first { it.translationOnnxModelId == "nllb_rtranslator_2_0_0" }

                val qualityKey = AppSettings.KEY_READER_TRANSLATION_OCR_QUALITY
                every { preferences.getString(qualityKey, any()) } returns "DETAILED"
                listenerSlot.captured.onSharedPreferenceChanged(preferences, qualityKey)
                val detailed = producer.first { it.translationOcrDetectionMaxSide == 2048 }
                (selected.translationContentSignature() == detailed.translationContentSignature()) shouldBe false
            }
        } finally {
            keepAlive.cancel()
        }
    }

    @Test
    fun `flipping the direction preference reaches reader settings while the reader is open`() = runBlocking {
        val repository = mockk<ContentDataRepository> {
            every { observeColorFilter(any()) } returns flowOf(null)
        }
        val producer = ReaderSettings.Producer(flowOf(1L), AppSettings(context), repository)
        producer.value.isContinuousHorizontalReversed shouldBe false

        initialRepublicationProcessed = CompletableDeferred()
        // Hold the producer active for the whole test, exactly like the open reader screen does.
        // StateFlow conflation swallows equal-value republications, so the barrier key changes an
        // observable field (optimization) to make the republication visible to this collector.
        val keepAlive = launch {
            producer.collect { value ->
                if (value.isReaderOptimizationEnabled) initialRepublicationProcessed.complete(Unit)
            }
        }
        listenerRegistered.await()

        // Barrier: an already-observed key must flow through and flip a visible field. Once this
        // completes, the producer's initial republication has been fully processed.
        isOptimizationPref = true
        listenerSlot.captured.onSharedPreferenceChanged(preferences, AppSettings.KEY_READER_OPTIMIZE)
        withTimeout(5.seconds) {
            initialRepublicationProcessed.await()
        }
        producer.value.isContinuousHorizontalReversed shouldBe false

        // The user flips the "Read right to left" switch of the horizontal mode.
        isReversedPref = true
        listenerSlot.captured.onSharedPreferenceChanged(
            preferences,
            AppSettings.KEY_READER_CONTINUOUS_HORIZONTAL_REVERSED,
        )

        withTimeout(5.seconds) {
            producer.first { it.isContinuousHorizontalReversed }
        }
        keepAlive.cancel()
    }

    @Test
    fun `producer observes E2E backend and bubble grouping keys and signatures exclude API keys`() = runBlocking<Unit> {
        val repository = mockk<ContentDataRepository> {
            every { observeColorFilter(any()) } returns flowOf(null)
        }
        val producer = ReaderSettings.Producer(flowOf(1L), AppSettings(context), repository)
        val keepAlive = launch { producer.collect {} }
        try {
            withTimeout(5.seconds) {
                listenerRegistered.await()
                isOptimizationPref = true
                listenerSlot.captured.onSharedPreferenceChanged(preferences, AppSettings.KEY_READER_OPTIMIZE)
                producer.first { it.isReaderOptimizationEnabled }

                every { preferences.getString(AppSettings.KEY_READER_E2E_API_ENDPOINT, any()) } returns "https://e2e.example/v1"
                listenerSlot.captured.onSharedPreferenceChanged(preferences, AppSettings.KEY_READER_E2E_API_ENDPOINT)
                val withEndpoint = producer.first { it.translationE2eApiEndpoint == "https://e2e.example/v1" }

                every { preferences.getString(AppSettings.KEY_READER_E2E_API_MODEL, any()) } returns "gemini-2.5-pro"
                listenerSlot.captured.onSharedPreferenceChanged(preferences, AppSettings.KEY_READER_E2E_API_MODEL)
                val withModel = producer.first { it.translationE2eApiModel == "gemini-2.5-pro" }

                every { preferences.getString(AppSettings.KEY_READER_E2E_API_PROVIDER_PRESET, any()) } returns "CUSTOM"
                listenerSlot.captured.onSharedPreferenceChanged(preferences, AppSettings.KEY_READER_E2E_API_PROVIDER_PRESET)
                val withPreset = producer.first { it.translationE2eApiProviderPreset == "CUSTOM" }

                every { preferences.getBoolean(AppSettings.KEY_READER_TRANSLATION_BUBBLE_GROUPING_ENABLED, any()) } returns false
                listenerSlot.captured.onSharedPreferenceChanged(preferences, AppSettings.KEY_READER_TRANSLATION_BUBBLE_GROUPING_ENABLED)
                val groupingOff = producer.first { !it.isTranslationBubbleGroupingEnabled }

                // In TWO_STAGE, E2E changes must not alter translationContentSignature.
                (withEndpoint.translationContentSignature() == withModel.translationContentSignature()) shouldBe true
                // In END_TO_END_API, E2E fields change signature while OCR/standard backend do not.
                val e2eBase = withPreset.copy(
                    translationPipelineMode = ReaderTranslationPipelineMode.END_TO_END_API,
                )
                val e2eWithOtherOcr = e2eBase.copy(
                    translationOcrEngine = ReaderOcrEngine.MLKIT,
                    translationMode = ReaderTranslationMode.API_ONLY,
                    translationApiEndpoint = "https://unused-std.example/v1",
                    translationOnnxModelId = "unused-onnx",
                    isTranslationBubbleGroupingEnabled = false,
                )
                (e2eBase.translationContentSignature() == e2eWithOtherOcr.translationContentSignature()) shouldBe true
                val e2eWithNewModel = e2eBase.copy(translationE2eApiModel = "gemini-2.5-flash")
                (e2eBase.translationContentSignature() == e2eWithNewModel.translationContentSignature()) shouldBe false
                groupingOff.isTranslationBubbleGroupingEnabled shouldBe false
            }
        } finally {
            keepAlive.cancel()
        }
    }
}
