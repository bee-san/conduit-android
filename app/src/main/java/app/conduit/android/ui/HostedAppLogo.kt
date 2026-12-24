package app.conduit.android.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import app.conduit.android.ui.theme.ConduitColors
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.svg.SvgDecoder
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

/** An app's logo on a white tile, which vendors draw them for, or its first letter while none is there. */
@Composable
internal fun HostedAppLogo(title: String, url: String?, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var loaded by remember(url) { mutableStateOf(false) }
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.24f))
            .background(if (loaded) Color.White else ConduitColors.SurfaceVariant)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                title.take(1).uppercase(), color = ConduitColors.AuraText, fontWeight = FontWeight.SemiBold,
                fontSize = with(LocalDensity.current) { (size * 0.44f).toSp() },
            )
        }
        if (url != null) {
            AsyncImage(
                model = url, contentDescription = null, imageLoader = HostedAppLogos.loader(context),
                onSuccess = { loaded = true }, modifier = Modifier.fillMaxSize().padding(size * 0.16f),
            )
        }
    }
}

/** Loads the logos, mostly SVGs, from the vendor's own server: no dashboard sign-in goes along, and none may be large. */
internal object HostedAppLogos {
    private const val MAX_BYTES = 512L * 1024
    private var loader: ImageLoader? = null

    @Synchronized
    fun loader(context: Context): ImageLoader = loader ?: ImageLoader.Builder(context.applicationContext)
        .components {
            val client = OkHttpClient.Builder().followSslRedirects(false).addInterceptor(::capped).build()
            add(OkHttpNetworkFetcherFactory(callFactory = { client }))
            add(SvgDecoder.Factory())
        }
        .build().also { loader = it }

    internal fun capped(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val body = response.peekBody(MAX_BYTES + 1)
        response.close()
        if (body.contentLength() > MAX_BYTES) throw IOException("The logo is too large")
        return response.newBuilder().body(body).build()
    }
}
