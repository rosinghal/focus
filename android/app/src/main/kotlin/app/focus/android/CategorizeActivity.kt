package app.focus.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.focus.core.AppCategory
import app.focus.core.SITE_SNOOZE_MS
import app.focus.core.assignSiteCategory
import app.focus.core.categoriesOf

/** Shown over an app that has no category yet: modes decide what to block by category, so it is sorted before it opens. */
class CategorizeActivity : ComponentActivity() {
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val site = intent.getStringExtra(EXTRA_SITE)
        val label = site ?: appLabel(this, pkg)
        val config = loadConfig(this)
        logEvent(this, "CategorizeActivity shown for ${site ?: pkg}")
        setContent {
            ScreenRoot {
                Column(Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Which category is $label?", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp))
                    Text(
                        if (site != null) "You have spent 15 minutes on this website in the last 24 hours. Pick a category so your modes can block or allow it, or skip it. You can change it later in the Categories tab."
                        else "Focus has not sorted this app yet. Pick a category to open it. Your modes block or allow whole categories, and you can change it later in the Categories tab.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        categoriesOf(config.definitions).filter { it != AppCategory.BROWSERS }.forEach { category ->
                            OutlinedButton(onClick = { if (site != null) chooseSite(config, site, category) else choose(config, pkg, category) }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                                Text(category.label)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (site != null) QuietButton("Not now, ask again tomorrow", {
                        saveSiteSnoozedUntil(this@CategorizeActivity, site, System.currentTimeMillis() + SITE_SNOOZE_MS)
                        finish()
                    }) else QuietButton("Not now, go home", ::goHome)
                }
            }
        }
    }

    private fun choose(config: app.focus.core.Config, pkg: String, category: AppCategory) {
        val definitions = config.definitions
        saveConfig(this, config.copy(definitions = definitions.copy(categoryOverrides = definitions.categoryOverrides + (pkg to category))))
        logEvent(this, "$pkg sorted into ${category.label}")
        EnforcementService.start(this)
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    private fun chooseSite(config: app.focus.core.Config, site: String, category: AppCategory) {
        saveConfig(this, config.copy(definitions = assignSiteCategory(config.definitions, site, category)))
        logEvent(this, "$site sorted into ${category.label}")
        EnforcementService.start(this)
        finish()
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    @Deprecated("Back must not open the unsorted app")
    override fun onBackPressed() {
        val site = intent.getStringExtra(EXTRA_SITE)
        if (site == null) return goHome()
        saveSiteSnoozedUntil(this, site, System.currentTimeMillis() + SITE_SNOOZE_MS)
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_SITE = "site"
    }
}
