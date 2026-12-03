package com.dat.danthings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

enum class Page { Home, Update, Island }

/** Mỗi mục trong menu. Thêm mục mới = thêm 1 dòng vào danh sách `menu` trong HomeScreen. */
data class MenuEntry(
    val title: String,
    val icon: ImageVector,
    val badge: Boolean,
    val subtitle: String,
    val page: Page
)

@Composable
fun DanApp(tick: Int, startPage: Page) {
    val ctx = LocalContext.current
    var page by remember { mutableStateOf(startPage) }

    LaunchedEffect(Unit) {
        UpdateState.load(ctx)   // hiện badge ngay từ lần kiểm tra trước
        UpdateState.check(ctx)  // rồi kiểm tra lại ngầm
    }
    BackHandler(enabled = page != Page.Home) { page = Page.Home }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Dan.BgTop, Dan.Bg, Dan.BgBottom)))
    ) {
        CompositionLocalProvider(LocalContentColor provides Dan.Text) {
            when (page) {
                Page.Home -> HomeScreen(tick) { page = it }
                Page.Update -> UpdateScreen { page = Page.Home }
                Page.Island -> IslandScreen(tick) { page = Page.Home }
            }
        }
    }
}

// ───────────────────────── Thành phần dùng chung ─────────────────────────

@Composable
fun RoundIconButton(
    icon: ImageVector,
    desc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: Boolean = false
) {
    Box(modifier) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Dan.Surface2)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, desc, tint = Dan.Text)
        }
        if (badge) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(14.dp)
                    .background(Dan.Lime, CircleShape)
                    .border(2.dp, Dan.Bg, CircleShape)
            )
        }
    }
}

@Composable
fun Logo(size: Int) {
    Image(
        painter = painterResource(R.drawable.logo_mark),
        contentDescription = "Danthings",
        modifier = Modifier.size(size.dp),
        colorFilter = ColorFilter.tint(Dan.Lime)
    )
}

fun isIgnoringBattery(ctx: Context): Boolean =
    ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

// ───────────────────────── Trang chủ ─────────────────────────

@Composable
fun HomeScreen(tick: Int, go: (Page) -> Unit) {
    val ctx = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val info = UpdateState.info
    val batteryOk = remember(tick) { isIgnoringBattery(ctx) }
    val menu = listOf(
        MenuEntry(
            "Cập nhật", Icons.Rounded.Refresh, info != null,
            if (info != null) "Có bản mới ${info.versionName}" else "Kiểm tra bản mới",
            Page.Update
        )
        // , MenuEntry("Mục mới", Icons.Rounded.XXX, false, "Mô tả ngắn", Page.Xxx)
    )
    BackHandler(enabled = menuOpen) { menuOpen = false }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo(46)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Công cụ cá nhân", color = Dan.Muted, fontSize = 13.sp)
                        Text("Danthings", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                    }
                    RoundIconButton(
                        Icons.Rounded.Menu, "Menu", { menuOpen = true },
                        badge = info != null
                    )
                }
            }
            item {
                Text(
                    "Tính năng",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
            items(Features.all, key = { it.id }) { FeatureCard(it, tick) { p -> go(p) } }
            if (!batteryOk) item { BatteryCard() }
        }

        // Nền tối mờ, bấm vào để đóng panel
        AnimatedVisibility(visible = menuOpen, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { menuOpen = false }
            )
        }
        // Panel menu trượt ra từ cạnh phải
        AnimatedVisibility(
            visible = menuOpen,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it }
        ) {
            MenuPanel(menu, onClose = { menuOpen = false }) { menuOpen = false; go(it) }
        }
    }
}

@Composable
fun MenuPanel(entries: List<MenuEntry>, onClose: () -> Unit, onPick: (Page) -> Unit) {
    val ctx = LocalContext.current
    Column(
        Modifier
            .fillMaxHeight()
            .width(300.dp)
            .clip(RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp))
            .background(Dan.Surface)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Menu", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            RoundIconButton(Icons.Rounded.Close, "Đóng menu", onClose)
        }
        Spacer(Modifier.height(28.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            entries.forEach { m ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Dan.Surface2)
                        .clickable { onPick(m.page) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(46.dp).background(Dan.Lime, CircleShape),
                        contentAlignment = Alignment.Center
                    ) { Icon(m.icon, null, tint = Dan.OnLime) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(m.subtitle, color = Dan.Muted, fontSize = 13.sp)
                    }
                    if (m.badge) {
                        Box(Modifier.size(12.dp).background(Dan.Lime, CircleShape))
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text("Danthings v${Updater.currentName(ctx)}", color = Dan.Muted, fontSize = 13.sp)
    }
}

@Composable
fun FeatureCard(f: Feature, tick: Int, onOpen: (Page) -> Unit) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(FeatureStore.isEnabled(ctx, f.id)) }
    val granted = remember(tick) { f.isPermissionGranted(ctx) }
    val target = f.page

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Dan.Surface)
            .then(if (target != null) Modifier.clickable { onOpen(target) } else Modifier)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(46.dp).background(Dan.Lime, CircleShape),
            contentAlignment = Alignment.Center
        ) { Icon(f.icon, null, tint = Dan.OnLime) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(f.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(f.description, color = Dan.Muted, fontSize = 13.sp)
            if (on && !granted) {
                Text(
                    f.permissionHint,
                    color = Dan.Warn,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = on && granted,
            onCheckedChange = { want ->
                on = want
                FeatureStore.setEnabled(ctx, f.id, want)
                if (want && !granted) f.permissionIntent(ctx)?.let { ctx.startActivity(it) }
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Dan.OnLime,
                checkedTrackColor = Dan.Lime,
                checkedBorderColor = Dan.Lime,
                uncheckedThumbColor = Dan.Muted,
                uncheckedTrackColor = Dan.Surface2,
                uncheckedBorderColor = Dan.Muted
            )
        )
    }
}

/** Chỉ hiện khi app CHƯA được tắt tối ưu pin; tắt rồi sẽ tự ẩn. */
@Composable
fun BatteryCard() {
    val ctx = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .border(1.dp, Dan.Lime.copy(alpha = 0.6f), RoundedCornerShape(24.dp))
            .clickable {
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${ctx.packageName}")
                    )
                )
            }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Warning, null, tint = Dan.Lime)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Tắt tối ưu pin", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Để Samsung không tự tắt Danthings khi chạy nền. Bấm để cho phép.",
                color = Dan.Muted,
                fontSize = 13.sp
            )
        }
    }
}

// ───────────────────────── Trang Cập nhật ─────────────────────────

@Composable
fun UpdateScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val info = UpdateState.info
    val busy = UpdateState.busy
    val progress = UpdateState.progress

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(48.dp)) {
            RoundIconButton(
                Icons.AutoMirrored.Rounded.ArrowBack, "Quay lại", onBack,
                Modifier.align(Alignment.CenterStart)
            )
            Text(
                "Cập nhật",
                modifier = Modifier.align(Alignment.Center),
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(28.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Dan.Surface)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Logo(76)
            Spacer(Modifier.height(14.dp))
            Text("Danthings", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text("Phiên bản ${Updater.currentName(ctx)}", color = Dan.Muted, fontSize = 14.sp)
        }
        Spacer(Modifier.height(16.dp))

        if (info != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(Dan.Lime)
                    .padding(22.dp)
            ) {
                Text("Có bản mới", color = Dan.OnLime.copy(alpha = 0.7f), fontSize = 13.sp)
                Text(
                    "v${info.versionName}",
                    color = Dan.OnLime,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (info.notes.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(info.notes, color = Dan.OnLime, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(UpdateState.status, color = Dan.Muted, fontSize = 13.sp)
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Dan.Surface)
                    .padding(20.dp)
            ) {
                Text(
                    UpdateState.status.ifBlank { "Chưa kiểm tra" },
                    fontSize = 15.sp
                )
            }
        }

        Spacer(Modifier.weight(1f))

        if (progress >= 0) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                color = Dan.Lime,
                trackColor = Dan.Surface2
            )
            Spacer(Modifier.height(8.dp))
            Text("Đang tải $progress%", color = Dan.Muted, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = { scope.launch { UpdateState.check(ctx) } },
                enabled = !busy,
                shape = CircleShape,
                border = BorderStroke(1.5.dp, Dan.Lime),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Dan.Lime),
                modifier = Modifier.weight(1f).height(56.dp)
            ) { Text("Kiểm tra", fontSize = 16.sp, fontWeight = FontWeight.Medium) }

            if (info != null) {
                Button(
                    onClick = { scope.launch { UpdateState.install(ctx) } },
                    enabled = !busy,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Dan.Lime,
                        contentColor = Dan.OnLime,
                        disabledContainerColor = Dan.Surface2,
                        disabledContentColor = Dan.Muted
                    ),
                    modifier = Modifier.weight(1.4f).height(56.dp)
                ) { Text("Cập nhật", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
