package app.reactiondrawer.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.reactiondrawer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal enum class GalleryStyle(val label: Int) {
    Compact(R.string.daily_compact), Comfortable(R.string.daily_comfortable), List(R.string.daily_list)
}
internal enum class StartView(val label: Int) {
    Library(R.string.lib_library), Collections(R.string.org_collections), Last(R.string.daily_last_view)
}
internal enum class DrawerDestination(val label: Int) {
    Library(R.string.lib_library), Inbox(R.string.lib_inbox), Collections(R.string.org_collections),
    Duplicates(R.string.daily_duplicates)
}

internal class DrawerPreferences(context: Context) {
    private val disk = context.getSharedPreferences("layout", Context.MODE_PRIVATE)
    var style by mutableStateOf(enumValue<GalleryStyle>("style", GalleryStyle.Comfortable))
        private set
    var tileSize by mutableFloatStateOf(disk.getFloat("tileSize", 98f))
        private set
    var fill by mutableStateOf(disk.getBoolean("fill", false))
        private set
    var titles by mutableStateOf(disk.getBoolean("titles", true))
        private set
    var tags by mutableStateOf(disk.getBoolean("tags", true))
        private set
    var formats by mutableStateOf(disk.getBoolean("formats", false))
        private set
    var animation by mutableStateOf(disk.getBoolean("animation", true))
        private set
    var showInbox by mutableStateOf(disk.getBoolean("showInbox", false))
        private set
    var preferMessaging by mutableStateOf(disk.getBoolean("preferMessaging", true))
        private set
    var start by mutableStateOf(enumValue<StartView>("start", StartView.Library))
        private set

    private inline fun <reified T : Enum<T>> enumValue(key: String, fallback: T) =
        enumValues<T>().firstOrNull { it.name == disk.getString(key, null) } ?: fallback

    fun initialPage() = when (start) {
        StartView.Library -> DrawerDestination.Library
        StartView.Collections -> DrawerDestination.Collections
        StartView.Last -> enumValue<DrawerDestination>("last", DrawerDestination.Library)
    }

    fun rememberPage(page: DrawerDestination) { disk.edit().putString("last", page.name).apply() }
    fun chooseStyle(value: GalleryStyle) {
        style = value
        disk.edit().putString("style", value.name).apply()
    }
    fun resize(value: Float) { tileSize = value.coerceIn(65f, 235f) }
    fun saveSize() { disk.edit().putFloat("tileSize", tileSize).apply() }
    fun switchFill(value: Boolean) { fill = value; put("fill", value) }
    fun switchTitles(value: Boolean) { titles = value; put("titles", value) }
    fun switchTags(value: Boolean) { tags = value; put("tags", value) }
    fun switchFormats(value: Boolean) { formats = value; put("formats", value) }
    fun switchAnimation(value: Boolean) { animation = value; put("animation", value) }
    fun switchInbox(value: Boolean) { showInbox = value; put("showInbox", value) }
    fun switchMessaging(value: Boolean) { preferMessaging = value; put("preferMessaging", value) }
    fun chooseStart(value: StartView) { start = value; disk.edit().putString("start", value.name).apply() }
    private fun put(key: String, value: Boolean) { disk.edit().putBoolean(key, value).apply() }
}

@Composable
internal fun LayoutControls(prefs: DrawerPreferences) {
    Text(stringResource(R.string.daily_gallery_style), style = MaterialTheme.typography.titleSmall)
    Column {
        GalleryStyle.entries.forEach { style ->
            ChoiceRow(stringResource(style.label), prefs.style == style) { prefs.chooseStyle(style) }
        }
    }
    Text(stringResource(R.string.daily_tile_size), style = MaterialTheme.typography.titleSmall)
    Slider(prefs.tileSize, prefs::resize, valueRange = 65f..235f, onValueChangeFinished = prefs::saveSize,
        enabled = prefs.style != GalleryStyle.List)
    SwitchRow(R.string.daily_fill, prefs.fill, prefs::switchFill)
    SwitchRow(R.string.daily_labels, prefs.titles, prefs::switchTitles)
    SwitchRow(R.string.lib_manual_tags, prefs.tags, prefs::switchTags)
    SwitchRow(R.string.lib_format, prefs.formats, prefs::switchFormats)
    SwitchRow(R.string.daily_animation, prefs.animation, prefs::switchAnimation)
}

@Composable
internal fun SettingsScreen(prefs: DrawerPreferences, context: Context, onBack: () -> Unit,
    onIndex: () -> Unit, onBackup: () -> Unit) {
    var showLicense by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    if (showLicense) RetortLicenseDialog(context) { showLicense = false }
    val sizes by produceState<Pair<Long, Long>?>(null, context) {
        value = withContext(Dispatchers.IO) {
            fun bytes(dir: File) = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            bytes(File(context.filesDir, "media")) to bytes(File(context.cacheDir, "thumbnails-v1"))
        }
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Mark(Glyph.Back, stringResource(R.string.lib_back)) }
                Text(stringResource(R.string.daily_settings), style = MaterialTheme.typography.titleLarge)
            }
        }
        HorizontalDivider()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.daily_layout), style = MaterialTheme.typography.titleLarge)
            LayoutControls(prefs)
            HorizontalDivider()
            Text(stringResource(R.string.daily_start), style = MaterialTheme.typography.titleSmall)
            StartView.entries.forEach {
                ChoiceRow(stringResource(it.label), prefs.start == it) { prefs.chooseStart(it) }
            }
            SwitchRow(R.string.daily_show_inbox, prefs.showInbox, prefs::switchInbox)
            HorizontalDivider()
            Text(stringResource(R.string.daily_sharing), style = MaterialTheme.typography.titleLarge)
            SwitchRow(R.string.daily_prefer_messaging, prefs.preferMessaging, prefs::switchMessaging)
            TextButton(onClick = onIndex) { Text(stringResource(R.string.org_image_text)) }
            TextButton(onClick = onBackup) { Text(stringResource(R.string.lib_backup)) }
            HorizontalDivider()
            Text(stringResource(R.string.daily_about), style = MaterialTheme.typography.titleLarge)
            val packageInfo = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0) }
            Text(stringResource(R.string.daily_version, packageInfo.versionName.orEmpty()))
            Text(stringResource(R.string.daily_licenses))
            TextButton(onClick = { showLicense = true }) { Text(stringResource(R.string.daily_view_license)) }
            TextButton(onClick = {
                try {
                    uriHandler.openUri("https://github.com/ytypo123/retort/releases")
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, R.string.daily_no_browser, Toast.LENGTH_SHORT).show()
                }
            }) { Text(stringResource(R.string.daily_release_source)) }
            sizes?.let { (media, cache) ->
                Text(stringResource(R.string.daily_storage,
                    android.text.format.Formatter.formatShortFileSize(context, media),
                    android.text.format.Formatter.formatShortFileSize(context, cache)))
            }
        }
    }
}

@Composable
private fun RetortLicenseDialog(context: Context, onClose: () -> Unit) {
    val license by produceState<Result<String>?>(null, context) {
        value = withContext(Dispatchers.IO) {
            try {
                Result.success(context.assets.open("licenses/retort-GPL-3.0.txt").bufferedReader().use { it.readText() })
            } catch (error: IOException) {
                Result.failure(error)
            }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.daily_view_license)) },
        text = {
            val result = license
            if (result == null) {
                CircularProgressIndicator()
            } else {
                SelectionContainer(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(result.getOrNull() ?: stringResource(R.string.lib_read_error))
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_close)) } }
    )
}

@Composable
private fun ChoiceRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
        Text(text)
    }
}

@Composable
private fun SwitchRow(label: Int, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        val name = stringResource(label)
        Text(name, Modifier.weight(1f))
        Switch(enabled, onChange, modifier = Modifier.semantics { contentDescription = name })
    }
}
