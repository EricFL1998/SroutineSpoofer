package com.samsung.android.app.routines

import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

private const val GMS_PACKAGE = "com.google.android.gms"
private val statusCardRadius = 28.dp
private val statusCardShape = GlassShape(statusCardRadius)

class TransportActivity : ComponentActivity() {
    private var spoofRevision by mutableStateOf(0)
    private var spoofObserver: ContentObserver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        window.isNavigationBarContrastEnforced = false
        ModeMirrorHost.ensureStarted(this)
        SpoofFrameworkConnection.connect()
        spoofObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                spoofRevision++
            }
        }
        contentResolver.registerContentObserver(TransportProvider.SPOOF_URI, false, spoofObserver!!)
        setContent {
            val theme = remember { ThemeController(ColorSchemeMode.System) }
            MiuixTheme(controller = theme) {
                SpoofStatusScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SpoofFrameworkConnection.refreshScope()
        spoofRevision++
    }

    override fun onDestroy() {
        super.onDestroy()
        spoofObserver?.let { contentResolver.unregisterContentObserver(it) }
    }

    @Composable
    private fun SpoofStatusScreen() {
        val binding = SpoofFrameworkConnection.binding
        var gmsVerified by remember { mutableStateOf(TransportProvider.isGmsSpoofVerifiedThisBoot(this)) }
        var modeStatus by remember { mutableStateOf(ModeMirrorHost.statusOf(this)) }
        var modeCount by remember { mutableIntStateOf(ModeMirrorHost.countOf(this)) }

        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) {
                runCatching { contentResolver.call(TransportProvider.URI, "ping", null, null) }
            }
        }

        LaunchedEffect(binding, spoofRevision) {
            while (true) {
                gmsVerified = TransportProvider.isGmsSpoofVerifiedThisBoot(this@TransportActivity)
                modeStatus = ModeMirrorHost.statusOf(this@TransportActivity)
                modeCount = ModeMirrorHost.countOf(this@TransportActivity)
                delay(1500)
            }
        }

        val succeeded = binding != null && binding.scope.contains(GMS_PACKAGE) && gmsVerified
        val modeSummary = when (modeStatus) {
            ModeMirrorHost.STATUS_SENT -> stringResource(R.string.mode_sync_sent, modeCount)
            ModeMirrorHost.STATUS_SENDING -> stringResource(R.string.mode_sync_sending)
            ModeMirrorHost.STATUS_WAITING_WATCH -> stringResource(R.string.mode_sync_waiting_watch, modeCount)
            ModeMirrorHost.STATUS_WAITING_SOURCE -> stringResource(R.string.mode_sync_waiting_source)
            ModeMirrorHost.STATUS_ERROR -> stringResource(R.string.mode_sync_failed)
            else -> null
        }
        val scheme = MiuixTheme.colorScheme
        val dark = scheme.background.luminance() < 0.5f
        val background = if (dark) Color(0xFF111924) else Color(0xFFEFF4FB)
        val fill = if (dark) Color(0xE61F2B41) else Color(0xCFFAFEFF)
        val rim = remember(dark) {
            Brush.linearGradient(
                if (dark) listOf(Color(0x39E1F0FF), Color(0x0AFFFFFF), Color(0x226B94BC))
                else listOf(Color.White, Color(0x58FFFFFF), Color(0x504987B5)),
            )
        }
        val accent = if (succeeded) {
            if (dark) Color(0xFF9DE5CB) else Color(0xFF096449)
        } else {
            if (dark) Color(0xFFFFA8A8) else Color(0xFFC62828)
        }

        Scaffold(containerColor = background) { insets ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .glassBackdrop(background)
                    .padding(insets)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlassCard(
                    modifier = Modifier
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                        .border(1.dp, rim, statusCardShape),
                    cornerRadius = statusCardRadius,
                    insideMargin = PaddingValues(horizontal = 28.dp, vertical = 36.dp),
                    colors = GlassCardDefaults.colors(color = fill, contentColor = scheme.onSurface),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(
                                    accent.copy(alpha = if (dark) 0.16f else 0.11f),
                                    RoundedCornerShape(22.dp),
                                )
                                .border(1.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(22.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = ImageVector.vectorResource(
                                    if (succeeded) R.drawable.ic_spoof_ok else R.drawable.ic_spoof_fail,
                                ),
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                                tint = accent,
                            )
                        }
                        Text(
                            text = stringResource(if (succeeded) R.string.spoof_success else R.string.spoof_failed),
                            color = scheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 24.sp,
                            lineHeight = 30.sp,
                        )
                        if (modeSummary != null) {
                            Text(
                                text = modeSummary,
                                color = scheme.onSurfaceVariantSummary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.glassBackdrop(base: Color): Modifier = drawWithCache {
    val dark = base.luminance() < 0.5f
    val upper = Brush.radialGradient(
        colors = listOf(if (dark) Color(0xFF294969) else Color(0xFFC9DDF8), Color.Transparent),
        center = Offset(size.width * 0.92f, size.height * 0.15f),
        radius = (size.maxDimension * 0.66f).coerceAtLeast(1f),
    )
    val lower = Brush.radialGradient(
        colors = listOf(if (dark) Color(0xFF203B4A) else Color(0xFFD5EBF0), Color.Transparent),
        center = Offset(size.width * 0.02f, size.height * 0.91f),
        radius = (size.maxDimension * 0.57f).coerceAtLeast(1f),
    )
    onDrawBehind {
        drawRect(base)
        drawRect(upper)
        drawRect(lower)
    }
}

private object SpoofFrameworkConnection : XposedServiceHelper.OnServiceListener {
    private var registered = false
    private val main = Handler(Looper.getMainLooper())
    var binding by mutableStateOf<Binding?>(null)
        private set

    fun connect() {
        if (!registered) {
            registered = true
            XposedServiceHelper.registerListener(this)
        }
    }

    fun refreshScope() {
        val current = binding ?: return
        runCatching { binding = current.copy(scope = current.service.scope.toSet()) }
    }

    override fun onServiceBind(service: XposedService) {
        val connected = runCatching {
            if (service.apiVersion < 102) return
            Binding(service, service.scope.toSet())
        }.getOrNull() ?: return
        main.post { binding = connected }
    }

    override fun onServiceDied(service: XposedService) {
        main.post { if (binding?.service == service) binding = null }
    }

    data class Binding(val service: XposedService, val scope: Set<String>)
}
