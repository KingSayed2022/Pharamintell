package com.example.apqr.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.apqr.domain.CapabilityVerdict
import com.example.apqr.ui.theme.PqColors
import com.example.apqr.ui.theme.PqMonoFont
import java.util.Locale

@Composable
fun PqSectionCard(
    title: String? = null,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = PqColors.PureSurface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, PqColors.CrispBorder)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (title != null) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = PqColors.ClinicalNavy)
                        if (!subtitle.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
                        }
                    }
                    if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
                }
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}

@Composable
fun PqKpiTile(label: String, value: String, accent: Color, icon: ImageVector? = null, sublabel: String? = null, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = PqColors.PureSurface, shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, PqColors.CrispBorder)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Box(modifier = Modifier.size(26.dp).background(accent.copy(alpha = 0.12f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(label, style = MaterialTheme.typography.labelMedium, color = PqColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Text(value, fontFamily = PqMonoFont, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = accent)
            if (!sublabel.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(sublabel, style = MaterialTheme.typography.bodySmall, color = PqColors.InkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun PqStatusPill(text: String, fg: Color, bg: Color, border: Color = fg.copy(alpha = 0.25f), modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = bg, shape = RoundedCornerShape(999.dp), border = BorderStroke(1.dp, border)) {
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@Composable
fun VerdictBadge(verdict: CapabilityVerdict, modifier: Modifier = Modifier) {
    val (fg, bg, bdr) = when (verdict) {
        CapabilityVerdict.HIGHLY_CAPABLE, CapabilityVerdict.CAPABLE -> Triple(PqColors.PassEmerald, PqColors.PassEmeraldTint, PqColors.PassEmeraldBorder)
        CapabilityVerdict.MARGINAL -> Triple(PqColors.WarnAmber, PqColors.WarnAmberTint, PqColors.WarnAmberBorder)
        CapabilityVerdict.NOT_CAPABLE -> Triple(PqColors.FailCrimson, PqColors.FailCrimsonTint, PqColors.FailCrimsonBorder)
        CapabilityVerdict.INFORMATIONAL -> Triple(PqColors.InfoSlateBlue, PqColors.InfoSlateTint, PqColors.InfoSlateBlue.copy(alpha = 0.25f))
        CapabilityVerdict.INSUFFICIENT_DATA -> Triple(PqColors.InkSecondary, PqColors.SubtleSurface, PqColors.StrongBorder)
    }
    PqStatusPill(verdict.shortLabel, fg, bg, bdr, modifier)
}

@Composable
fun MonoStatCell(label: String, value: String, highlight: Color = PqColors.InkPrimary, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = PqColors.PorcelainCanvas, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, PqColors.CrispBorder)) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
            Spacer(Modifier.height(2.dp))
            Text(value, fontFamily = PqMonoFont, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = highlight, maxLines = 1)
        }
    }
}

fun fmtNum(v: Double?, decimals: Int = 2): String {
    if (v == null || v.isNaN() || v.isInfinite()) return "—"
    return if (kotlin.math.abs(v) >= 1000) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.${decimals}f", v)
}
