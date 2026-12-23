package com.phoneuse.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.phoneuse.app.ThemeMode

/** Design tokens for the light and dark themes. */
@Immutable
data class PuColors(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val line: Color,
    val lineSoft: Color,
    val inputBorder: Color,
    val text: Color,
    val textSub: Color,
    /** Secondary body text (step lines, card bodies). */
    val text2: Color,
    val bubble: Color,
    /** The user's own words in the conversation. */
    val userBubble: Color,
    val onUserBubble: Color,
    /** What the agent says, on [bg]. */
    val agentBubble: Color,
    /** Fill of primary buttons, send/stop and switches: the text colour. */
    val primary: Color,
    val onPrimary: Color,
    /**
     * Highlights (selected states, links, the agent's orb). The app is black and white: these are the text colour,
     * the neutral grey fill and the input line, never a hue.
     */
    val accent: Color,
    val onAccent: Color,
    val accentText: Color,
    val accentSoft: Color,
    val accentBorder: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dangerBorder: Color,
    val money: Color,
    val moneySoft: Color,
    val moneyBorder: Color,
    val secure: Color,
    val secureSoft: Color,
    val secureBorder: Color,
    val success: Color,
    val successSoft: Color,
    /** Sunken boxes inside cards (file lists, quoted content). */
    val sunken: Color,
    val chip: Color,
    val segmentBg: Color,
    val segmentOn: Color,
    val switchOff: Color,
    val radioOff: Color,
    val scrim: Color,
    val glow: Color,
    val agentDot: Color,
    val liveBg: Color,
    val liveBorder: Color,
    val liveText: Color,
    /** Memory: used-memory chips, the "기억했어요" line. */
    val memory: Color,
    val memorySoft: Color,
    val memoryText: Color,
    /** Background of a memory the app is not sure about ("맞나요?"). */
    val guessBg: Color,
    /** The soft light behind the agent on the home and voice screens: cool above, warm below. */
    val skyTop: Color,
    val skyMid: Color,
)

val LightPu = PuColors(
    dark = false,
    bg = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    line = Color(0xFFEBEBED),
    lineSoft = Color(0xFFF1F1F4),
    inputBorder = Color(0xFFE4E4E8),
    text = Color(0xFF17171B),
    textSub = Color(0xFF747477),
    text2 = Color(0xFF3A3A42),
    bubble = Color(0xFFF4F4F7),
    userBubble = Color(0xFF17171B),
    onUserBubble = Color(0xFFFFFFFF),
    agentBubble = Color(0xFFF4F4F7),
    primary = Color(0xFF17171B),
    onPrimary = Color(0xFFFFFFFF),
    accent = Color(0xFF17171B),
    onAccent = Color(0xFFFFFFFF),
    accentText = Color(0xFF17171B),
    accentSoft = Color(0xFFF4F4F7),
    accentBorder = Color(0xFFE4E4E8),
    danger = Color(0xFFD6292F),
    dangerSoft = Color(0xFFFDECEC),
    dangerBorder = Color(0xFFF6CDCE),
    money = Color(0xFF0B7350),
    moneySoft = Color(0xFFE2F4EC),
    moneyBorder = Color(0xFFBFE4D3),
    secure = Color(0xFF17171B),
    secureSoft = Color(0xFFF4F4F7),
    secureBorder = Color(0xFFE4E4E8),
    success = Color(0xFF0B8457),
    successSoft = Color(0xFFE2F4EC),
    sunken = Color(0xFFF5F5F8),
    chip = Color(0xFFF4F4F5),
    segmentBg = Color(0xFFF0F0F3),
    segmentOn = Color(0xFFFFFFFF),
    switchOff = Color(0xFFCBD0D9),
    radioOff = Color(0xFFA8AFBB),
    scrim = Color(0x5C0B0E14),
    glow = Color(0xFF17171B),
    agentDot = Color(0xFF17171B),
    liveBg = Color(0xFFF4F4F7),
    liveBorder = Color(0xFFE4E4E8),
    liveText = Color(0xFF17171B),
    memory = Color(0xFFA34617),
    memorySoft = Color(0xFFFFF1E7),
    memoryText = Color(0xFF4A3428),
    guessBg = Color(0xFFFFF6E3),
    skyTop = Color(0xFFFFFFFF),
    skyMid = Color(0xFFFFFFFF),
)

val DarkPu = PuColors(
    dark = true,
    bg = Color(0xFF19191A),
    surface = Color(0xFF1B1B21),
    line = Color(0xFF303039),
    lineSoft = Color(0xFF26262C),
    inputBorder = Color(0xFF343436),
    text = Color(0xFFF8F8F8),
    textSub = Color(0xFFACABB8),
    text2 = Color(0xFFD6D6DE),
    bubble = Color(0xFF292930),
    userBubble = Color(0xFFF8F8FB),
    onUserBubble = Color(0xFF17171B),
    agentBubble = Color(0xFF292930),
    primary = Color(0xFFF8F8FB),
    onPrimary = Color(0xFF17171B),
    accent = Color(0xFFF8F8FB),
    onAccent = Color(0xFF17171B),
    accentText = Color(0xFFF8F8F8),
    accentSoft = Color(0xFF292930),
    accentBorder = Color(0xFF343436),
    danger = Color(0xFFFF8A86),
    dangerSoft = Color(0xFF3A1B1D),
    dangerBorder = Color(0xFF5E2A2D),
    money = Color(0xFF5FD3A5),
    moneySoft = Color(0xFF12312A),
    moneyBorder = Color(0xFF1F4F42),
    secure = Color(0xFFF8F8FB),
    secureSoft = Color(0xFF292930),
    secureBorder = Color(0xFF343436),
    success = Color(0xFF4FD1A0),
    successSoft = Color(0xFF12312A),
    sunken = Color(0xFF24242C),
    chip = Color(0xFF2C2C2E),
    segmentBg = Color(0xFF24242C),
    segmentOn = Color(0xFF343943),
    switchOff = Color(0xFF3B414C),
    radioOff = Color(0xFF5B6370),
    scrim = Color(0x99000000),
    glow = Color(0xFFF8F8FB),
    agentDot = Color(0xFFF8F8FB),
    liveBg = Color(0xFF292930),
    liveBorder = Color(0xFF343436),
    liveText = Color(0xFFF8F8F8),
    memory = Color(0xFFFFB58A),
    memorySoft = Color(0xFF33241B),
    memoryText = Color(0xFFF3DDD0),
    guessBg = Color(0xFF2E2717),
    skyTop = Color(0xFF19191A),
    skyMid = Color(0xFF19191A),
)

val LocalPu = staticCompositionLocalOf { LightPu }

/** Shorthand for the current palette. */
val pu: PuColors
    @Composable get() = LocalPu.current

/** The phone's own sans-serif: it has the Hangul and Arabic of the device and shows at once, offline too. */
val PuSans: FontFamily = FontFamily.SansSerif

/** Code, file paths and sign-in codes. */
val PuMono: FontFamily = FontFamily.Monospace

/** Times, distances and counts: the text face with figures of one width. */
val MonoStyle = TextStyle(fontFamily = PuSans, fontFeatureSettings = "tnum")

private val BaseText = TextStyle(fontFamily = PuSans, fontSize = 15.sp, lineHeight = 23.sp, letterSpacing = (-0.1).sp)

private val PuTypography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = PuSans),
        displayMedium = t.displayMedium.copy(fontFamily = PuSans),
        displaySmall = t.displaySmall.copy(fontFamily = PuSans),
        headlineLarge = t.headlineLarge.copy(fontFamily = PuSans),
        headlineMedium = t.headlineMedium.copy(fontFamily = PuSans),
        headlineSmall = t.headlineSmall.copy(fontFamily = PuSans),
        titleLarge = t.titleLarge.copy(fontFamily = PuSans),
        titleMedium = t.titleMedium.copy(fontFamily = PuSans),
        titleSmall = t.titleSmall.copy(fontFamily = PuSans),
        bodyLarge = BaseText,
        bodyMedium = BaseText,
        bodySmall = t.bodySmall.copy(fontFamily = PuSans),
        labelLarge = t.labelLarge.copy(fontFamily = PuSans),
        labelMedium = t.labelMedium.copy(fontFamily = PuSans),
        labelSmall = t.labelSmall.copy(fontFamily = PuSans),
    )
}

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** [fontScale]: Settings "글자 크기", on top of the system font size. Enables Android 12+ Material You Dynamic Color. */
@Composable
fun PhoneUseTheme(
    dark: Boolean,
    fontScale: Float = 1f,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val basePu = if (dark) DarkPu else LightPu
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> darkColorScheme(
            primary = basePu.primary, onPrimary = basePu.onPrimary, background = basePu.bg, onBackground = basePu.text,
            surface = basePu.surface, onSurface = basePu.text, onSurfaceVariant = basePu.textSub, outline = basePu.inputBorder,
            outlineVariant = basePu.line, error = basePu.danger, surfaceContainerLow = basePu.surface, surfaceContainer = basePu.surface,
            surfaceContainerHigh = basePu.surface, surfaceContainerHighest = basePu.surface, scrim = Color.Black,
        )
        else -> lightColorScheme(
            primary = basePu.primary, onPrimary = basePu.onPrimary, background = basePu.bg, onBackground = basePu.text,
            surface = basePu.surface, onSurface = basePu.text, onSurfaceVariant = basePu.textSub, outline = basePu.inputBorder,
            outlineVariant = basePu.line, error = basePu.danger, surfaceContainerLow = basePu.surface, surfaceContainer = basePu.surface,
            surfaceContainerHigh = basePu.surface, surfaceContainerHighest = basePu.surface, scrim = Color.Black,
        )
    }
    // Harmonize PuColors tokens with the active Material 3 / Dynamic Color scheme.
    val c = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        basePu.copy(
            bg = scheme.background,
            surface = scheme.surfaceContainerLow,
            line = scheme.outlineVariant,
            lineSoft = scheme.surfaceContainerHigh,
            inputBorder = scheme.outline,
            text = scheme.onSurface,
            textSub = scheme.onSurfaceVariant,
            text2 = scheme.onSurface.copy(alpha = 0.85f),
            bubble = scheme.surfaceContainerHigh,
            userBubble = scheme.primary,
            onUserBubble = scheme.onPrimary,
            agentBubble = scheme.secondaryContainer,
            primary = scheme.primary,
            onPrimary = scheme.onPrimary,
            accent = scheme.primary,
            onAccent = scheme.onPrimary,
            accentText = scheme.primary,
            accentSoft = scheme.secondaryContainer,
            accentBorder = scheme.outlineVariant,
            sunken = scheme.surfaceContainer,
            chip = scheme.surfaceContainerHigh,
            segmentBg = scheme.surfaceContainerHighest,
            segmentOn = scheme.surfaceContainerLowest,
            glow = scheme.primary,
            agentDot = scheme.primary,
            skyTop = scheme.background,
            skyMid = scheme.background,
        )
    } else {
        basePu
    }
    val selection = TextSelectionColors(handleColor = c.accent, backgroundColor = c.accent.copy(alpha = 0.22f))
    MaterialTheme(colorScheme = scheme, typography = PuTypography) {
        CompositionLocalProvider(
            LocalPu provides c,
            androidx.compose.foundation.text.selection.LocalTextSelectionColors provides selection,
        ) {
            if (fontScale == 1f) {
                content()
            } else {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale * fontScale), content = content)
            }
        }
    }
}
