package ru.rockxi.fff.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.rockxi.fff.model.AppAccent
import ru.rockxi.fff.model.AppCatalog
import ru.rockxi.fff.model.FffApplication
import ru.rockxi.fff.navigation.Destination
import ru.rockxi.fff.ui.theme.FffLine
import ru.rockxi.fff.ui.theme.FffLauncherGraphite
import ru.rockxi.fff.ui.theme.FffMetrics
import ru.rockxi.fff.ui.theme.FffMint
import ru.rockxi.fff.ui.theme.FffMuted
import ru.rockxi.fff.ui.theme.FffSurface
import ru.rockxi.fff.ui.theme.FffText
import ru.rockxi.fff.ui.theme.FffViolet
import ru.rockxi.fff.update.UpdateRequests

@Composable
fun LauncherScreen(onOpen: (Destination, androidx.compose.ui.geometry.Offset) -> Unit) {
    val uriHandler = LocalUriHandler.current
    Column(
        Modifier.fillMaxSize().background(FffLauncherGraphite).statusBarsPadding().navigationBarsPadding()
            .padding(horizontal = FffMetrics.pageGutter),
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(12.dp))
        BrandBar()
        Spacer(Modifier.height(24.dp))
        AccentLabel("PERSONAL OPERATING SYSTEM", FffMint)
        Text("Приложения", color = FffText, fontSize = 38.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Твои инструменты, данные и агенты — в одном приватном пространстве.",
            color = FffMuted,
            fontSize = 14.sp,
            lineHeight = 21.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
        )
        OutlinedButton(
            onClick = UpdateRequests::requestCheck,
            modifier = Modifier.fillMaxWidth().heightIn(min = FffMetrics.touchTarget),
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
            Text("Проверить обновления", modifier = Modifier.padding(start = 8.dp))
        }
        Text(
            "Данные о продуктах: perek.us",
            color = FffMuted,
            fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable { uriHandler.openUri("https://perek.us") }
                .padding(vertical = 14.dp),
        )
        Text(
            "Powered by fatsecret Platform API",
            color = FffMuted,
            fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable { uriHandler.openUri("https://platform.fatsecret.com") }
                .padding(vertical = 14.dp),
        )
        Text("●  LOCAL FIRST  ·  PRIVATE BY DESIGN", color = FffMint.copy(alpha = .7f), fontSize = 10.sp,
            fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, modifier = Modifier.padding(vertical = 12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(24.dp))
            .background(FffSurface).border(1.dp, FffLine, RoundedCornerShape(24.dp)).padding(4.dp)) {
            AppCatalog.applications.forEach { app ->
                val center = remember { arrayOf(androidx.compose.ui.geometry.Offset.Zero) }
                Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                    .clickable { onOpen(app.destination, center[0]) }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(dockIcon(app), contentDescription = app.name, tint = if (app.accent == AppAccent.Mint) FffMint else FffViolet,
                        modifier = Modifier.size(32.dp).onGloballyPositioned {
                            center[0] = it.positionInRoot() + androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f)
                        })
                    Text(app.name, color = FffText, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun BrandBar() {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF141B22))
                .border(1.dp, Color(0xFF33414D), RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) { Text("F", color = FffMint, fontWeight = FontWeight.Black) }
        Text("FFF", color = FffText, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
            modifier = Modifier.padding(start = 10.dp))
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(7.dp).background(FffMint, CircleShape))
        Text("  SECURE LINK", color = FffMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace,
            letterSpacing = 1.sp)
    }
}

private fun dockIcon(app: FffApplication): ImageVector = when (app.destination) {
        Destination.Launcher -> Icons.Rounded.Dashboard
        Destination.Finance -> Icons.Rounded.AccountBalanceWallet
        Destination.RemoteControl -> Icons.Rounded.Terminal
        Destination.Harness -> Icons.Rounded.AutoAwesome
        Destination.Gym -> Icons.Rounded.FitnessCenter
        Destination.Calories -> Icons.Rounded.RestaurantMenu
    }

@Composable
private fun GridDecoration(accent: Color) {
    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        repeat(4) { Box(Modifier.width(1.dp).fillMaxHeight().background(accent.copy(alpha = .06f))) }
    }
}

@Composable
private fun AccentLabel(text: String, accent: Color) {
    Text(text, color = accent, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp, modifier = Modifier.padding(bottom = 7.dp))
}

@Composable
fun ModulePlaceholder(kicker: String, title: String, description: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Spacer(Modifier.height(52.dp))
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onBack).padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад", tint = FffMuted)
            Text("Все приложения", color = FffMuted, modifier = Modifier.padding(start = 7.dp), fontSize = 13.sp)
        }
        Spacer(Modifier.height(36.dp))
        AccentLabel(kicker, FffMint)
        Text(title, color = FffText, fontWeight = FontWeight.SemiBold, fontSize = 34.sp)
        Text(description, color = FffMuted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 12.dp))
        Spacer(Modifier.height(30.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(FffSurface)
                .border(1.dp, FffLine, RoundedCornerShape(16.dp)).padding(24.dp),
        ) { Text("Модуль готов к подключению данных", color = FffMint, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
    }
}
