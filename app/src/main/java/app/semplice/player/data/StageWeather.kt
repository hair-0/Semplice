package app.semplice.player.data

import android.content.Context
import android.content.SharedPreferences
import android.location.Address
import android.location.Geocoder
import android.os.Build
import app.semplice.player.BuildConfig
import app.semplice.player.plugins.consume
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

internal enum class StageSky { LOCAL, CLEAR, CLOUDS, RAIN, SNOW, STORM }
internal fun stageSky(code: String): StageSky = when {
    "thunder" in code -> StageSky.STORM
    "snow" in code || "sleet" in code -> StageSky.SNOW
    "rain" in code -> StageSky.RAIN
    "cloud" in code || "fog" in code -> StageSky.CLOUDS
    "clear" in code || "fair" in code -> StageSky.CLEAR
    else -> StageSky.LOCAL
}

internal fun stageHoliday(month: Int, day: Int): Boolean = when (month) {
    1 -> day == 1
    2 -> day == 14
    10 -> day == 31
    12 -> day == 24 || day == 25 || day == 31
    else -> false
}

/** Opt-in stays on this device. No location permission or background jobs. */
internal object StageWeather {
    private val fetch = Mutex()
    private val client by lazy {
        OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).followRedirects(false).build()
    }
    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("pixel_weather", Context.MODE_PRIVATE)
    private const val host = "https://api.met.no/weatherapi/locationforecast/2.0/compact"
    private const val hour = 3_600_000L

    fun city(context: Context) = prefs(context).getString("city", "").orEmpty()
    fun forget(context: Context) = prefs(context).edit().clear().putString("city", "").apply()

    @Suppress("DEPRECATION")
    suspend fun choose(context: Context, city: String): Boolean {
        val location = try {
            withTimeoutOrNull(12_000L) {
                if (!Geocoder.isPresent()) return@withTimeoutOrNull null
                val geo = Geocoder(context)
                if (Build.VERSION.SDK_INT >= 33) {
                    suspendCancellableCoroutine<Address?> { listener ->
                        geo.getFromLocationName(city, 1, object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) = listener.resume(addresses.firstOrNull())
                            override fun onError(errorMessage: String?) = listener.resume(null)
                        })
                    }
                } else withContext(Dispatchers.IO) { geo.getFromLocationName(city, 1)?.firstOrNull() }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return false
        if (!location.hasLatitude() || !location.hasLongitude()) return false
        val origin = String.format(Locale.ROOT, "lat=%.2f&lon=%.2f", location.latitude, location.longitude)
        prefs(context).edit().clear().putString("city", city).putString("origin", origin).apply()
        return true
    }

    suspend fun sky(context: Context): StageSky = fetch.withLock {
        val prefs = prefs(context)
        val origin = prefs.getString("origin", null) ?: return StageSky.LOCAL
        val now = System.currentTimeMillis()
        val cached = stageSky(prefs.getString("sky", "").orEmpty())
        val expiry = prefs.getLong("expires", 0)
        if (expiry > now) return cached
        val request = Request.Builder().url("$host?$origin")
            .header("User-Agent", "Semplice/${BuildConfig.VERSION_NAME} github.com/hair-0/Semplice")
            .apply { prefs.getString("modified", null)?.let { header("If-Modified-Since", it) } }.build()
        try {
            client.consume(request) { response ->
                check(response.isSuccessful || response.code == 304)
                val value = if (response.code == 304) prefs.getString("sky", "").orEmpty() else {
                    check(!response.body.source().request(1_048_577L))
                    val rows = Json.parseToJsonElement(response.body.string()).jsonObject
                        .getValue("properties").jsonObject.getValue("timeseries").jsonArray
                    rows.first().jsonObject.getValue("data").jsonObject.getValue("next_1_hours")
                        .jsonObject.getValue("summary").jsonObject.getValue("symbol_code").jsonPrimitive.content
                }
                if (prefs.getString("origin", null) != origin) return@consume StageSky.LOCAL
                val until = response.headers.getDate("Expires")?.time ?: 0L
                prefs.edit().putString("sky", value).putLong("expires", maxOf(until, now + hour))
                    .putString("modified", response.header("Last-Modified") ?: prefs.getString("modified", null)).apply()
                stageSky(value)
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            if (prefs.getString("origin", null) == origin)
                prefs.edit().putLong("expires", now + 600_000L).remove("sky").remove("modified").apply()
            StageSky.LOCAL
        }
    }
}
