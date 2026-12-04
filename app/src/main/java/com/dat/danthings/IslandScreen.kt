package com.dat.danthings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import kotlin.math.roundToInt

@Composable
fun IslandScreen(tick: Int, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var dx by remember { mutableFloatStateOf(IslandPrefs.dx(ctx)) }
    var dy by remember { mutableFloatStateOf(IslandPrefs.dy(ctx)) }
    var dw by remember { mutableFloatStateOf(IslandPrefs.dw(ctx)) }

    val a11y = IslandAccess.accessibilityEnabled(ctx)
    val listenerOk = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    val ready = a11y && listenerOk && IslandHub.service != null

    // Hiện island thử trên màn hình thật trong lúc ở trang này (chạy lại khi quay về từ Cài đặt)
    DisposableEffect(tick) {
        IslandHub.service?.setCalibrating(true)
        onDispose { IslandHub.service?.setCalibrating(false) }
    }
    LaunchedEffect(dx, dy, dw) {
        IslandPrefs.set(ctx, dx, dy, dw)
        IslandHub.service?.refreshGeometry()
    }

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
                "Dynamic Island",
                modifier = Modifier.align(Alignment.Center),
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(24.dp))

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Dan.Surface)
                    .padding(20.dp)
            ) {
                Text("Căn chỉnh island", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                if (ready) {
                    Text(
                        "Island thử đang hiện ở camera. Kéo các thanh trượt cho đến khi nó ôm khít lỗ camera và đáy ngang đáy camera. Giá trị được lưu ngay.",
                        color = Dan.Muted,
                        fontSize = 13.sp
                    )
                } else {
                    Text(
                        "Chưa thể hiện viên thuốc thử. Cần bật dịch vụ Trợ năng của Danthings và quyền Truy cập thông báo, rồi quay lại trang này. Island chỉ hiện khi máy ở chiều dọc.",
                        color = Dan.Warn,
                        fontSize = 13.sp
                    )
                    if (!a11y) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                            shape = CircleShape,
                            border = BorderStroke(1.5.dp, Dan.Lime),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Dan.Lime)
                        ) { Text("Mở cài đặt Trợ năng", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                    }
                }
            }

            SliderRow("Ngang", dx, -40f..40f) { dx = it }
            SliderRow("Đáy (cao/thấp)", dy, -20f..20f) { dy = it }
            SliderRow("Độ rộng", dw, -60f..60f) { dw = it }

            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { dx = 0f; dy = 0f; dw = 0f },
                    shape = CircleShape,
                    border = BorderStroke(1.5.dp, Dan.Lime),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Dan.Lime),
                    modifier = Modifier.weight(1f).height(56.dp)
                ) { Text("Đặt lại", fontSize = 16.sp, fontWeight = FontWeight.Medium) }
                Button(
                    onClick = onBack,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Dan.Lime,
                        contentColor = Dan.OnLime
                    ),
                    modifier = Modifier.weight(1f).height(56.dp)
                ) { Text("Xong", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Dan.Surface)
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text("${value.roundToInt()} dp", color = Dan.Muted, fontSize = 14.sp)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Dan.Lime,
                activeTrackColor = Dan.Lime,
                inactiveTrackColor = Dan.Surface2
            )
        )
    }
}
