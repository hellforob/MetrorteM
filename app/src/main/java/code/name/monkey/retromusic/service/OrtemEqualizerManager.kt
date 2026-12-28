package code.name.monkey.retromusic.service

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import androidx.annotation.RequiresApi
import code.name.monkey.retromusic.util.logE
import kotlin.math.abs

@RequiresApi(Build.VERSION_CODES.P)
class OrtemEqualizerManager private constructor(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("ortem_eq_prefs", Context.MODE_PRIVATE)
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var fallbackEqualizer: Equalizer? = null
    private var fallbackLoudness: LoudnessEnhancer? = null
    private var currentSessionId: Int = 0

    @Volatile
    var isFallbackMode: Boolean = false
        private set

    var onEqStateChangedListener: ((Boolean) -> Unit)? = null
    val bandFrequencies = floatArrayOf(
        31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
    )

    val bandLabels = arrayOf(
        "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
    )

    private val bandGains = FloatArray(10) { index ->
        prefs.getFloat("band_$index", 0f)
    }

    var isEnabled: Boolean
        get() = prefs.getBoolean("eq_enabled", false)
        set(value) {
            prefs.edit().putBoolean("eq_enabled", value).apply()
            applyEnabledState(value)
            onEqStateChangedListener?.invoke(value)
        }

    var isDynamicPunchEnabled: Boolean
        get() = prefs.getBoolean("dynamic_punch_enabled", true)
        set(value) {
            prefs.edit().putBoolean("dynamic_punch_enabled", value).apply()
            applyDynamicsChain()
        }

    var loudnessGainMb: Int
        get() = prefs.getInt("loudness_gain_mb", 300)
        set(value) {
            val clamped = value.coerceIn(0, 1000)
            prefs.edit().putInt("loudness_gain_mb", clamped).apply()
            applyDynamicsChain()
        }

    var preAmpDb: Float
        get() = prefs.getFloat("preamp_db", 0f)
        set(value) {
            val clamped = value.coerceIn(-12f, 0f)
            prefs.edit().putFloat("preamp_db", clamped).apply()
            applyPreAmp(clamped)
        }

    var isAutoPreAmpEnabled: Boolean
        get() = prefs.getBoolean("auto_preamp_enabled", true)
        set(value) {
            prefs.edit().putBoolean("auto_preamp_enabled", value).apply()
            if (value) recalculateAutoPreAmp()
        }

    fun getBandGain(index: Int): Float = if (index in 0..9) bandGains[index] else 0f

    fun saveCustomPreset(slot: Int) {
        val editor = prefs.edit()
        for (i in 0..9) {
            editor.putFloat("custom_${slot}_band_$i", bandGains[i])
        }
        editor.putInt("custom_${slot}_loudness", loudnessGainMb)
        editor.putBoolean("custom_${slot}_saved", true)
        editor.apply()
    }

    fun hasCustomPreset(slot: Int): Boolean = prefs.getBoolean("custom_${slot}_saved", false)

    fun loadCustomPreset(slot: Int): FloatArray {
        val gains = FloatArray(10) { i ->
            prefs.getFloat("custom_${slot}_band_$i", 0f)
        }
        loudnessGainMb = prefs.getInt("custom_${slot}_loudness", 0)
        for (i in 0..9) {
            setBandGain(i, gains[i])
        }
        return gains
    }

    private fun buildMbc(enabled: Boolean): DynamicsProcessing.Mbc {
        return DynamicsProcessing.Mbc(true, enabled, 4).apply {
            setBand(0, DynamicsProcessing.MbcBand(enabled, 120f, 15f, 120f, 2.0f, -18f, 6f, -35f, 1.0f, 0f, 1.5f))
            setBand(1, DynamicsProcessing.MbcBand(enabled, 800f, 20f, 100f, 1.5f, -16f, 6f, -35f, 1.0f, 0f, 0.5f))
            setBand(2, DynamicsProcessing.MbcBand(enabled, 4500f, 10f, 80f, 1.6f, -15f, 4f, -35f, 1.0f, 0f, 1.0f))
            setBand(3, DynamicsProcessing.MbcBand(enabled, 20000f, 5f, 60f, 1.8f, -18f, 4f, -35f, 1.0f, 0f, 1.5f))
        }
    }

    private fun buildLimiter(): DynamicsProcessing.Limiter {
        val loudnessDb = loudnessGainMb / 100f
        val limiterActive = isDynamicPunchEnabled || loudnessDb > 0f
        return DynamicsProcessing.Limiter(
            true,
            limiterActive,
            0,
            1.5f,
            90.0f,
            10.0f,
            -0.8f,
            loudnessDb
        )
    }

    private fun applyDynamicsChain() {
        if (isFallbackMode) {
            applyFallbackLoudness()
            return
        }
        try {
            dynamicsProcessing?.let { dp ->
                dp.setMbcAllChannelsTo(buildMbc(isDynamicPunchEnabled))
                dp.setLimiterAllChannelsTo(buildLimiter())
            }
        } catch (t: Throwable) {
            logE("Error actualizando cadena DSP (MBC + Limiter/Loudness): ${t.message}")
            handleDynamicsRuntimeFailure()
        }
    }

    private fun applyPreAmp(db: Float) {
        if (isFallbackMode) return
        try {
            dynamicsProcessing?.setInputGainAllChannelsTo(db)
        } catch (t: Throwable) {
            logE("Error ajustando Pre-Amp (inputGain): ${t.message}")
            handleDynamicsRuntimeFailure()
        }
    }

    fun recalculateAutoPreAmp(): Float {
        if (!isAutoPreAmpEnabled) return preAmpDb
        val maxBoost = bandGains.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        if (maxBoost <= 0f) {
            preAmpDb = 0f
            return 0f
        }

        var adjacentPenalty = 0f
        for (i in 0 until bandGains.size - 1) {
            if (bandGains[i] > 1.5f && bandGains[i + 1] > 1.5f) {
                adjacentPenalty += 0.5f
            }
        }
        adjacentPenalty = adjacentPenalty.coerceAtMost(1.5f)

        val targetPreAmp = (-(maxBoost + adjacentPenalty)).coerceIn(-12f, 0f)
        preAmpDb = targetPreAmp
        return targetPreAmp
    }

    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        if (currentSessionId == audioSessionId && (dynamicsProcessing != null || fallbackEqualizer != null)) {
            applyEnabledState(isEnabled)
            return
        }

        releaseEffectsOnly()
        currentSessionId = audioSessionId

        if (!isDynamicsProcessingSupported()) {
            logE("DynamicsProcessing no reportado por AudioEffect.queryEffects(); activando fallback.")
            attachFallbackEffects(audioSessionId)
            return
        }

        var createdDp: DynamicsProcessing? = null
        try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true,
                10,
                true,
                4,
                false,
                0,
                true
            ).build()

            config.setInputGainAllChannelsTo(preAmpDb)

            for (i in bandFrequencies.indices) {
                val band = DynamicsProcessing.EqBand(true, bandFrequencies[i], bandGains[i])
                config.setPreEqBandAllChannelsTo(i, band)
            }

            config.setMbcAllChannelsTo(buildMbc(isDynamicPunchEnabled))
            config.setLimiterAllChannelsTo(buildLimiter())

            createdDp = DynamicsProcessing(0, audioSessionId, config)
            createdDp.enabled = isEnabled

            dynamicsProcessing = createdDp
            isFallbackMode = false
        } catch (t: Throwable) {
            logE("Fallo al inicializar DynamicsProcessing en sesión $audioSessionId: ${t.message}")
            // Liberar inmediatamente la instancia fallida para evitar que deje la sesión muda
            try {
                createdDp?.release()
            } catch (_: Throwable) {
            }
            dynamicsProcessing = null
            attachFallbackEffects(audioSessionId)
        }
    }

    /**
     * Fallback seguro: usa el Equalizer y LoudnessEnhancer clásicos de Android si DynamicsProcessing
     * no está soportado o falla en el HAL del fabricante/ROM.
     */
    private fun attachFallbackEffects(audioSessionId: Int) {
        isFallbackMode = true
        try {
            val eq = Equalizer(0, audioSessionId)
            fallbackEqualizer = eq
            syncAllBandsToFallbackEq()
            eq.enabled = isEnabled
        } catch (t: Throwable) {
            logE("Fallback Equalizer tampoco disponible: ${t.message}")
            try {
                fallbackEqualizer?.release()
            } catch (_: Throwable) {
            }
            fallbackEqualizer = null
        }

        try {
            val loudness = LoudnessEnhancer(audioSessionId)
            fallbackLoudness = loudness
            applyFallbackLoudness()
            loudness.enabled = isEnabled && loudnessGainMb > 0
        } catch (t: Throwable) {
            logE("Fallback LoudnessEnhancer no disponible: ${t.message}")
            try {
                fallbackLoudness?.release()
            } catch (_: Throwable) {
            }
            fallbackLoudness = null
        }
    }

    private fun handleDynamicsRuntimeFailure() {
        val session = currentSessionId
        try {
            dynamicsProcessing?.release()
        } catch (_: Throwable) {
        } finally {
            dynamicsProcessing = null
        }
        if (session > 0) {
            attachFallbackEffects(session)
        }
    }

    /**
     * Mapea nuestras 10 bandas (31 Hz - 16 kHz) a las bandas disponibles del Equalizer clásico (normalmente 5).
     */
    private fun syncAllBandsToFallbackEq() {
        val eq = fallbackEqualizer ?: return
        try {
            val numBands = eq.numberOfBands.toInt()
            if (numBands <= 0) return
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()

            for (hwBand in 0 until numBands) {
                val centerFreqHz = eq.getCenterFreq(hwBand.toShort()) / 1000f
                // Buscar nuestra banda más cercana en frecuencia
                var closestIdx = 0
                var minDiff = Float.MAX_VALUE
                for (i in bandFrequencies.indices) {
                    val diff = abs(bandFrequencies[i] - centerFreqHz)
                    if (diff < minDiff) {
                        minDiff = diff
                        closestIdx = i
                    }
                }
                val targetMb = (bandGains[closestIdx] * 100f).toInt().coerceIn(minMb, maxMb)
                eq.setBandLevel(hwBand.toShort(), targetMb.toShort())
            }
        } catch (t: Throwable) {
            logE("Error sincronizando bandas en Equalizer fallback: ${t.message}")
        }
    }

    private fun applyFallbackLoudness() {
        try {
            fallbackLoudness?.let { le ->
                le.setTargetGain(loudnessGainMb)
                le.enabled = isEnabled && loudnessGainMb > 0
            }
        } catch (t: Throwable) {
            logE("Error aplicando LoudnessEnhancer fallback: ${t.message}")
        }
    }

    fun setBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0..9) return
        val clampedGain = gainDb.coerceIn(-15f, 15f)
        bandGains[bandIndex] = clampedGain
        prefs.edit().putFloat("band_$bandIndex", clampedGain).apply()

        if (isFallbackMode) {
            syncAllBandsToFallbackEq()
            return
        }

        try {
            val band = DynamicsProcessing.EqBand(true, bandFrequencies[bandIndex], clampedGain)
            dynamicsProcessing?.setPreEqBandAllChannelsTo(bandIndex, band)
            if (isAutoPreAmpEnabled) {
                recalculateAutoPreAmp()
            }
        } catch (t: Throwable) {
            logE("Band setting error $bandIndex: ${t.message}")
            handleDynamicsRuntimeFailure()
        }
    }

    fun resetAll() {
        loudnessGainMb = 0
        isDynamicPunchEnabled = true
        isAutoPreAmpEnabled = true
        for (i in 0..9) {
            setBandGain(i, 0f)
        }
        preAmpDb = 0f
    }

    private fun applyEnabledState(enabled: Boolean) {
        if (isFallbackMode) {
            try {
                fallbackEqualizer?.enabled = enabled
                fallbackLoudness?.enabled = enabled && loudnessGainMb > 0
            } catch (t: Throwable) {
                logE("Fallback equalizer state error: ${t.message}")
            }
            return
        }

        try {
            dynamicsProcessing?.enabled = enabled
        } catch (t: Throwable) {
            logE("Equalizer state error: ${t.message}")
            handleDynamicsRuntimeFailure()
        }
    }

    private fun releaseEffectsOnly() {
        try {
            dynamicsProcessing?.release()
        } catch (_: Throwable) {
        } finally {
            dynamicsProcessing = null
        }

        try {
            fallbackEqualizer?.release()
        } catch (_: Throwable) {
        } finally {
            fallbackEqualizer = null
        }

        try {
            fallbackLoudness?.release()
        } catch (_: Throwable) {
        } finally {
            fallbackLoudness = null
        }
    }

    fun release() {
        releaseEffectsOnly()
        currentSessionId = 0
    }

    companion object {
        @Volatile
        private var instance: OrtemEqualizerManager? = null

        @Volatile
        private var cachedDpSupport: Boolean? = null

        /**
         * Consulta al sistema de audio si realmente existe una implementación nativa
         * de DynamicsProcessing registrada antes de intentar instanciarla.
         */
        fun isDynamicsProcessingSupported(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            cachedDpSupport?.let { return it }

            val supported = try {
                val descriptors = AudioEffect.queryEffects()
                descriptors?.any { it.type == AudioEffect.EFFECT_TYPE_DYNAMICS_PROCESSING } == true
            } catch (t: Throwable) {
                logE("Error consultando AudioEffect.queryEffects(): ${t.message}")
                false
            }
            cachedDpSupport = supported
            return supported
        }

        fun getInstance(context: Context): OrtemEqualizerManager {
            return instance ?: synchronized(this) {
                instance ?: OrtemEqualizerManager(context.applicationContext).also { instance = it }
            }
        }
    }
}


