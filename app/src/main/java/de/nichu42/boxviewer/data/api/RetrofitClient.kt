package de.nichu42.boxviewer.data.api

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

object RetrofitClient {
    private const val BASE_URL = "https://api.opensensemap.org/"

    private val moshi = Moshi.Builder()
        .add(SenseBox::class.java, SenseBoxAdapter())
        .add(
            com.squareup.moshi.Types.newParameterizedType(List::class.java, SenseBox::class.java),
            BoxListAdapter()
        )
        .add(
            com.squareup.moshi.Types.newParameterizedType(List::class.java, String::class.java),
            StatsAdapter()
        )
        .add(Measurement::class.java, MeasurementAdapter())
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val debugBodyLogger = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BODY
    }
    private val debugHeadersLogger = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.HEADERS
    }

    // Shared OkHttpClient for all network calls (including Photon/Nominatim geocoding).
    // Reusing avoids per-geocode ConnectionPool/Dispatcher thread spikes in cached state.
    val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(ApiLoggingInterceptor())
        .addInterceptor { chain ->
            // In release, BODY buffers entire JSON into heap (50 KB per call) for logcat.
            // Gate behind BuildConfig.DEBUG so background widget refreshes don't spike Anon RSS.
            // Streamed bulk CSV downloads (/boxes/data) use HEADERS even in debug so
            // HttpLoggingInterceptor never buffers multi-megabyte responses before the byte budget runs.
            if (!de.nichu42.boxviewer.BuildConfig.DEBUG) {
                chain.proceed(chain.request())
            } else if (chain.request().url.encodedPath.endsWith("/boxes/data")) {
                debugHeadersLogger.intercept(chain)
            } else {
                debugBodyLogger.intercept(chain)
            }
        }
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", "BoxViewer/${de.nichu42.boxviewer.BuildConfig.VERSION_NAME} (contact: nichu42@42bit.email)")
                .build()
            chain.proceed(request)
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    val api: OpenSenseMapApi by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(OpenSenseMapApi::class.java)
    }
}
