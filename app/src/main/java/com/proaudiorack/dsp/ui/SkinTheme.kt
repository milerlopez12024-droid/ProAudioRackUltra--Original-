package com.proaudiorack.dsp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.remember
import androidx.compose.ui.composed

/** Tipo de acabado del chasis (cambia la textura procedural y la miniatura). */
enum class Finish { BRUSHED, CARBON, WOOD, GLASS, GRID, CAMO, FLAT, MESH }

/** Colores completos de un tema de hardware. */
data class SkinPalette(
    val bg: Color,
    val chassisTop: Color,
    val chassisBottom: Color,
    val panel: Color,
    val panelEdge: Color,
    val accent: Color,
    val accent2: Color,
    val text: Color,
    val textDim: Color,
    val led: Color,
    val screw: Color,
    val knobBody: Color,
    val knobCap: Color,
    val display: Color,
    val grid: Color,
    val side2: Color,
    val finish: Finish
)

private fun c(v: Long) = Color(v)

/** 15 skins únicos. */
enum class RackSkin(val label: String, val palette: SkinPalette) {
    ARCTIC_SILVER_STUDIO(
        "Arctic Silver Studio",
        SkinPalette(c(0xFFB9BEC6), c(0xFFE4E7EC), c(0xFF9AA0AA), c(0xFFD3D7DE), c(0xFF8A909B), c(0xFF1E88E5), c(0xFF00B0FF),
            c(0xFF1A1D22), c(0xFF4A505A), c(0xFF00E676), c(0xFF6E737C), c(0xFF2B2E34), c(0xFFC8CCD3), c(0xFF0D1620), c(0xFF2A3A4C), c(0xFFB3202D), Finish.BRUSHED)
    ),
    CLASSIC_VINTAGE_TUBE(
        "Classic Vintage Tube",
        SkinPalette(c(0xFF2A1A10), c(0xFF6B4528), c(0xFF3A2414), c(0xFF4B3020), c(0xFF8A6238), c(0xFFFFB300), c(0xFFFF7043),
            c(0xFFF5E6C8), c(0xFFB59A74), c(0xFFFF9100), c(0xFFC9A66B), c(0xFF1C130C), c(0xFFE8D2A4), c(0xFF1A1008), c(0xFF4A331F), c(0xFFA02828), Finish.WOOD)
    ),
    STEALTH_CARBON_PRO(
        "Stealth Carbon Pro",
        SkinPalette(c(0xFF050506), c(0xFF1C1D20), c(0xFF0B0B0D), c(0xFF141518), c(0xFF2C2E33), c(0xFFE0E0E0), c(0xFF9E9E9E),
            c(0xFFECECEC), c(0xFF7D7F85), c(0xFFFFFFFF), c(0xFF55575C), c(0xFF0A0A0B), c(0xFF3A3C41), c(0xFF020203), c(0xFF202226), c(0xFFC62828), Finish.CARBON)
    ),
    CYBERPUNK_NEON_RACK(
        "Cyberpunk Neon Rack",
        SkinPalette(c(0xFF0A0614), c(0xFF1B1030), c(0xFF0D0820), c(0xFF140B2A), c(0xFFFF2BD6), c(0xFF00F0FF), c(0xFFFF2BD6),
            c(0xFFE8F8FF), c(0xFF8A7FB5), c(0xFF39FF14), c(0xFF6A4CA8), c(0xFF0A0618), c(0xFF2A1A52), c(0xFF05030C), c(0xFF2A1450), c(0xFFFF1744), Finish.GLASS)
    ),
    CAR_AUDIO_SPL(
        "Car Audio SPL",
        SkinPalette(c(0xFF0B0B0C), c(0xFF222426), c(0xFF111213), c(0xFF191A1C), c(0xFFFF3D00), c(0xFFFF3D00), c(0xFFFFC400),
            c(0xFFF2F2F2), c(0xFF8E9094), c(0xFFFF3D00), c(0xFF70737A), c(0xFF0E0F10), c(0xFF303236), c(0xFF050506), c(0xFF2B2D30), c(0xFFD50000), Finish.CARBON)
    ),
    GOLD_MASTER_EDITION(
        "Gold Master Edition",
        SkinPalette(c(0xFF1A1405), c(0xFFE8C766), c(0xFF9A7A22), c(0xFFC9A64A), c(0xFF6E5614), c(0xFF3E2A00), c(0xFF8A5A00),
            c(0xFF241A00), c(0xFF5E4710), c(0xFFFFE57F), c(0xFF7A5E18), c(0xFF2A1E04), c(0xFFF3DC8A), c(0xFF1A1405), c(0xFF6E5614), c(0xFF8E1B1B), Finish.BRUSHED)
    ),
    MILITARY_TACTICAL_FIELD(
        "Military Tactical Field",
        SkinPalette(c(0xFF141A10), c(0xFF4B5A38), c(0xFF2B3520), c(0xFF38452B), c(0xFF1C2314), c(0xFFC6D96B), c(0xFFFFB300),
            c(0xFFE3EBCB), c(0xFF8E9C72), c(0xFFFFB300), c(0xFF9CA68A), c(0xFF161C10), c(0xFF5C6B46), c(0xFF0B0F08), c(0xFF3A4A2C), c(0xFFB71C1C), Finish.CAMO)
    ),
    CRYSTAL_GLASSMORPHISM(
        "Crystal Glassmorphism",
        SkinPalette(c(0xFF1B2A44), c(0xFF8FB4E8), c(0xFF4F6FA8), c(0xFF6F8FC4), c(0xFFDCEBFF), c(0xFFFFFFFF), c(0xFF80D8FF),
            c(0xFFF4F9FF), c(0xFFC2D6F2), c(0xFF69F0AE), c(0xFFE3EEFF), c(0xFF23375C), c(0xFFDCEBFF), c(0xFF0F1B33), c(0xFF5878B0), c(0xFFFF5252), Finish.GLASS)
    ),
    RETRO_SYNTHWAVE_84(
        "Retro Synthwave 84",
        SkinPalette(c(0xFF12002B), c(0xFF3A0F6B), c(0xFF1E0545), c(0xFF2B0A55), c(0xFFFF4DA6), c(0xFFFF4DA6), c(0xFF29D8FF),
            c(0xFFFFE9FF), c(0xFFB080D8), c(0xFFFFD54F), c(0xFFC48BFF), c(0xFF14002E), c(0xFF5B1B9C), c(0xFF0A0018), c(0xFF6A2AA8), c(0xFFFF1744), Finish.GRID)
    ),
    HIGH_CONTRAST_DAYLIGHT(
        "High Contrast Daylight",
        SkinPalette(c(0xFFFFFFFF), c(0xFFFFFFFF), c(0xFFEDEDED), c(0xFFF7F7F7), c(0xFF000000), c(0xFF0000D6), c(0xFFD60000),
            c(0xFF000000), c(0xFF333333), c(0xFF008A00), c(0xFF000000), c(0xFFFFFFFF), c(0xFF000000), c(0xFFFFFFFF), c(0xFF999999), c(0xFFB00020), Finish.FLAT)
    ),
    OCEAN_DEEP_BLUE(
        "Ocean Deep Blue",
        SkinPalette(c(0xFF020B1A), c(0xFF0F3B66), c(0xFF06213D), c(0xFF0A2C4F), c(0xFF1E6FA8), c(0xFF4DD0E1), c(0xFF26C6DA),
            c(0xFFE0F7FA), c(0xFF7FA9C4), c(0xFF64FFDA), c(0xFF5C9BC4), c(0xFF041526), c(0xFF1B4F80), c(0xFF020A14), c(0xFF164A78), c(0xFFC62828), Finish.MESH)
    ),
    BLOOD_RED_STAGE(
        "Blood Red Stage",
        SkinPalette(c(0xFF110204), c(0xFF4A0A10), c(0xFF230408), c(0xFF33060B), c(0xFFB71C1C), c(0xFFFF5252), c(0xFFFFAB00),
            c(0xFFFFEAEA), c(0xFFC48A8A), c(0xFFFF1744), c(0xFFD07070), c(0xFF120204), c(0xFF6A1018), c(0xFF080102), c(0xFF5A1018), c(0xFFFF1744), Finish.CARBON)
    ),
    EMERALD_STUDIO(
        "Emerald Studio",
        SkinPalette(c(0xFF031208), c(0xFF0E4A2A), c(0xFF072514), c(0xFF0B3520), c(0xFF2E8B57), c(0xFF69F0AE), c(0xFFB9F6CA),
            c(0xFFE8FFF1), c(0xFF86B79A), c(0xFF76FF03), c(0xFF6FBF8E), c(0xFF04160B), c(0xFF1B6B40), c(0xFF020D06), c(0xFF1B5E3A), c(0xFFC62828), Finish.BRUSHED)
    ),
    ROSE_GOLD_BOUTIQUE(
        "Rose Gold Boutique",
        SkinPalette(c(0xFF2A1618), c(0xFFE8B4A6), c(0xFFB5766A), c(0xFFD39A8E), c(0xFF8A4F46), c(0xFF5A1F2A), c(0xFF8E3B4A),
            c(0xFF2E1215), c(0xFF6E3B38), c(0xFFFFF0E6), c(0xFF8A4F46), c(0xFF3A1D20), c(0xFFF6D3C8), c(0xFF22100F), c(0xFF8A5048), c(0xFFA3202F), Finish.BRUSHED)
    ),
    NEON_TERMINAL_GREEN(
        "Neon Terminal Green",
        SkinPalette(c(0xFF000300), c(0xFF0A140A), c(0xFF030803), c(0xFF061006), c(0xFF1E6B1E), c(0xFF39FF14), c(0xFFB6FF00),
            c(0xFFB6FFB0), c(0xFF4C8A4C), c(0xFF39FF14), c(0xFF2F7A2F), c(0xFF020602), c(0xFF123A12), c(0xFF000200), c(0xFF0F3A0F), c(0xFFFF3D00), Finish.MESH)
    );
}

/** 0 = chasis normal, 1 = chasis totalmente oscurecido (atenuación inteligente de ALWAYS-ON). */
val LocalDim = compositionLocalOf { 0f }

fun Color.dimmed(d: Float): Color = androidx.compose.ui.graphics.lerp(this, Color.Black, d.coerceIn(0f, 1f))

val LocalSkin = compositionLocalOf { RackSkin.ARCTIC_SILVER_STUDIO.palette }

@Composable
fun ProAudioRackTheme(skin: RackSkin, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSkin provides skin.palette) { content() }
}

/** Texto numérico de ancho fijo: sin saltos de línea ni vibración al cambiar de valor. */
@Composable
fun NumText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 10.sp,
    textAlign: TextAlign = TextAlign.Center,
    fontWeight: FontWeight = FontWeight.Medium
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = FontFamily.Monospace,
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontFeatureSettings = "tnum")
    )
}

/** Etiqueta de texto normal (una línea, sin desbordar). */
@Composable
fun LabelText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 9.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    textAlign: TextAlign = TextAlign.Center
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
    )
}

/** Tornillo Phillips dibujado. */
fun DrawScope.drawScrew(center: Offset, radius: Float, p: SkinPalette) {
    drawCircle(Brush.radialGradient(listOf(p.screw, p.screw.copy(alpha = 0.45f)), center, radius), radius, center)
    drawCircle(Color.Black.copy(alpha = 0.45f), radius, center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1f))
    drawLine(Color.Black.copy(alpha = 0.7f), Offset(center.x - radius * 0.6f, center.y), Offset(center.x + radius * 0.6f, center.y), strokeWidth = radius * 0.28f)
    drawLine(Color.Black.copy(alpha = 0.7f), Offset(center.x, center.y - radius * 0.6f), Offset(center.x, center.y + radius * 0.6f), strokeWidth = radius * 0.28f)
}

/** Textura del chasis según el acabado. */
fun DrawScope.drawFinish(p: SkinPalette, w: Float, h: Float) {
    drawRect(Brush.verticalGradient(listOf(p.chassisTop, p.chassisBottom)), size = Size(w, h))
    when (p.finish) {
        Finish.BRUSHED -> {
            var y = 0f
            var k = 0
            while (y < h) {
                val a = if (k % 3 == 0) 0.07f else 0.03f
                drawLine(Color.White.copy(alpha = a), Offset(0f, y), Offset(w, y), 1f)
                y += 3f
                k++
            }
        }
        Finish.CARBON -> {
            var x = -h
            while (x < w) {
                drawLine(Color.White.copy(alpha = 0.04f), Offset(x, 0f), Offset(x + h, h), 2f)
                drawLine(Color.Black.copy(alpha = 0.25f), Offset(x + h, 0f), Offset(x, h), 2f)
                x += 6f
            }
        }
        Finish.WOOD -> {
            var y = 0f
            var k = 0
            while (y < h) {
                val off = if (k % 2 == 0) 0f else 8f
                drawLine(Color.Black.copy(alpha = 0.18f), Offset(0f, y + off), Offset(w, y + off * 0.3f), 2f)
                y += 7f
                k++
            }
        }
        Finish.GLASS -> {
            drawRect(Color.White.copy(alpha = 0.08f), Offset.Zero, Size(w, h * 0.45f))
            drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, 1f), Offset(w, 1f), 1.5f)
        }
        Finish.GRID -> {
            var y = h * 0.55f
            while (y < h) {
                drawLine(p.accent.copy(alpha = 0.35f), Offset(0f, y), Offset(w, y), 1f)
                y += (y - h * 0.5f) * 0.35f + 4f
            }
            var x = 0f
            while (x <= w) {
                drawLine(p.accent2.copy(alpha = 0.25f), Offset(w / 2f, h * 0.55f), Offset(x, h), 1f)
                x += w / 12f
            }
        }
        Finish.CAMO -> {
            val blotches = 14
            for (i in 0 until blotches) {
                val bx = (i * 97 % 100) / 100f * w
                val by = (i * 53 % 100) / 100f * h
                drawCircle(Color.Black.copy(alpha = 0.16f), 10f + (i % 4) * 5f, Offset(bx, by))
            }
        }
        Finish.MESH -> {
            var x = 0f
            while (x < w) {
                drawLine(Color.Black.copy(alpha = 0.22f), Offset(x, 0f), Offset(x, h), 1f)
                x += 5f
            }
            var y = 0f
            while (y < h) {
                drawLine(Color.Black.copy(alpha = 0.22f), Offset(0f, y), Offset(w, y), 1f)
                y += 5f
            }
        }
        Finish.FLAT -> Unit
    }
}

/** Miniatura procedural de un skin para la galería. */
@Composable
fun SkinThumbnail(skin: RackSkin, selected: Boolean, modifier: Modifier = Modifier) {
    val p = skin.palette
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) p.accent else p.panelEdge, RoundedCornerShape(8.dp))
    ) {
        val w = size.width
        val h = size.height
        drawFinish(p, w, h)
        // orejas de rack con tornillos
        drawRect(p.panelEdge.copy(alpha = 0.55f), Offset.Zero, Size(w * 0.07f, h))
        drawRect(p.panelEdge.copy(alpha = 0.55f), Offset(w * 0.93f, 0f), Size(w * 0.07f, h))
        for (i in 0..2) {
            val y = h * (0.2f + 0.3f * i)
            drawScrew(Offset(w * 0.035f, y), w * 0.018f, p)
            drawScrew(Offset(w * 0.965f, y), w * 0.018f, p)
        }
        // pantalla con barras RTA
        val dx = w * 0.12f
        val dy = h * 0.12f
        val dw = w * 0.52f
        val dh = h * 0.42f
        drawRect(p.display, Offset(dx, dy), Size(dw, dh))
        drawRect(p.panelEdge, Offset(dx, dy), Size(dw, dh), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
        val bars = 12
        val bw = dw / (bars * 1.4f)
        for (i in 0 until bars) {
            val bh = dh * (0.25f + 0.65f * (((i * 37) % 11) / 11f))
            drawRect(if (i % 4 == 3) p.accent2 else p.accent, Offset(dx + bw * 0.4f + i * bw * 1.4f, dy + dh - bh), Size(bw, bh))
        }
        // perillas
        for (i in 0..2) {
            val cx = w * (0.72f + 0.1f * i)
            val cy = h * 0.3f
            val r = h * 0.11f
            drawCircle(Brush.radialGradient(listOf(p.knobCap, p.knobBody), Offset(cx, cy), r), r, Offset(cx, cy))
            drawLine(p.accent, Offset(cx, cy), Offset(cx + r * 0.6f, cy - r * 0.6f), 2f)
        }
        // franja de LEDs y módulo inferior
        drawRect(p.panel, Offset(w * 0.12f, h * 0.66f), Size(w * 0.76f, h * 0.24f))
        drawRect(p.panelEdge, Offset(w * 0.12f, h * 0.66f), Size(w * 0.76f, h * 0.24f), style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
        for (i in 0 until 8) {
            drawCircle(if (i < 5) p.led else p.led.copy(alpha = 0.25f), h * 0.025f, Offset(w * 0.16f + i * w * 0.032f, h * 0.78f))
        }
        for (i in 0 until 5) {
            val fx = w * (0.52f + i * 0.066f)
            drawRect(p.textDim.copy(alpha = 0.6f), Offset(fx, h * 0.70f), Size(w * 0.012f, h * 0.16f))
            drawRect(p.accent, Offset(fx - w * 0.01f, h * (0.72f + 0.02f * ((i * 3) % 4))), Size(w * 0.032f, h * 0.035f))
        }
    }
}

/** Galería de 15 skins: miniaturas en cuadrícula de 3 columnas. */
@Composable
fun SkinGallery(selected: RackSkin, onSelect: (RackSkin) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalSkin.current
    val all = RackSkin.values().toList()
    Column(modifier = modifier) {
        all.chunked(3).forEach { rowSkins ->
            Row(modifier = Modifier.padding(vertical = 4.dp)) {
                rowSkins.forEach { s ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                            .clickableNoRipple { onSelect(s) },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        SkinThumbnail(s, s == selected, Modifier.fillMaxWidthAspect())
                        LabelText(s.label, if (s == selected) p.accent else p.textDim, Modifier.padding(top = 2.dp), 8.sp)
                    }
                }
                repeat(3 - rowSkins.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Clic sin onda visual (los controles del rack tienen su propia respuesta). */
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = composed {
    clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
}

fun Modifier.fillMaxWidthAspect(): Modifier = this.fillMaxWidth().aspectRatio(1.9f)
