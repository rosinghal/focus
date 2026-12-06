package app.focus.android

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.focus.core.AppCategory
import app.focus.core.Entertainment

class MainActivity : ComponentActivity() {
    private var usageGranted by mutableStateOf(false)
    private var overlayGranted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        setContent {
            MaterialTheme {
                SettingsScreen(
                    usageGranted = usageGranted,
                    overlayGranted = overlayGranted,
                    initial = remember { loadEntertainment(this) },
                    onGrantUsage = { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                    onGrantOverlay = {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    },
                    onChange = {
                        saveEntertainment(this, it)
                        EnforcementService.start(this)
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        usageGranted = hasUsageAccess(this)
        overlayGranted = hasOverlayAccess(this)
        EnforcementService.start(this)
    }
}

@Composable
fun SettingsScreen(
    usageGranted: Boolean,
    overlayGranted: Boolean,
    initial: Entertainment,
    onGrantUsage: () -> Unit,
    onGrantOverlay: () -> Unit,
    onChange: (Entertainment) -> Unit,
) {
    var entertainment by remember { mutableStateOf(initial) }
    Column(
        Modifier.padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Focus", style = MaterialTheme.typography.headlineMedium)
        Text("Entertainment mode", style = MaterialTheme.typography.titleMedium)
        Text("Blocked app categories. Opening one asks how long you want.")
        AppCategory.entries.forEach { category ->
            val checked = category in entertainment.categories
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = checked, onCheckedChange = { on ->
                    val next = entertainment.copy(categories = if (on) entertainment.categories + category else entertainment.categories - category)
                    entertainment = next
                    onChange(next)
                })
                Text(category.label)
            }
        }
        Text("Permissions", style = MaterialTheme.typography.titleMedium)
        if (!usageGranted) Button(onClick = onGrantUsage) { Text("Allow usage access") } else Text("Usage access: granted")
        if (!overlayGranted) Button(onClick = onGrantOverlay) { Text("Allow display over other apps") } else Text("Display over other apps: granted")
    }
}
