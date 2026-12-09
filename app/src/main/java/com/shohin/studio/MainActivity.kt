package com.shohin.studio

import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shohin.studio.editing.FfmpegRenderEngine
import com.shohin.studio.editing.PromptInterpreter
import com.shohin.studio.editing.SmartEditPlanner
import com.shohin.studio.editing.VideoAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val Ink = Color(0xFF0B1020)
private val Panel = Color(0xFF151D30)
private val Accent = Color(0xFF7C9CFF)
private val Muted = Color(0xFF9AA8C2)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { StudioApp() }
    }
}

@Composable
private fun StudioApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableIntStateOf(0) }
    var selectedVideo by remember { mutableStateOf<Uri?>(null) }
    var videoName by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("Создай динамичный ролик на 40 секунд. Начни с сильного момента, убери скучные паузы.") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Выбери видео, чтобы начать монтаж.") }
    var outputUri by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedVideo = uri
            videoName = uri.lastPathSegment ?: "Видео выбрано"
            outputUri = null
            status = "Видео выбрано. Напиши задание и запусти AI-монтаж."
        }
    }

    fun startEditing() {
        val sourceUri = selectedVideo ?: return
        if (busy || prompt.isBlank()) return
        busy = true
        outputUri = null
        scope.launch {
            try {
                status = "Шаг 1/4 · Подготовка исходного видео…"
                val input = withContext(Dispatchers.IO) {
                    val file = File(context.cacheDir, "shohin_source_\${System.currentTimeMillis()}.mp4")
                    context.contentResolver.openInputStream(sourceUri).use { inputStream ->
                        requireNotNull(inputStream) { "Не удалось открыть исходный файл" }
                        file.outputStream().use { output -> inputStream.copyTo(output) }
                    }
                    require(file.length() > 0L) { "Исходный файл пуст" }
                    file
                }
                status = "Шаг 2/4 · Извлекаем кадры и анализируем изображение…"
                val analysis = VideoAnalyzer(context).analyze(sourceUri)
                status = "Шаг 3/4 · AI Director строит монтажный план по найденным сценам…"
                val request = PromptInterpreter.interpret(prompt)
                val edl = SmartEditPlanner.plan(analysis.scenes, request)
                require(edl.segments.isNotEmpty()) { "Не удалось построить монтажный план" }
                status = "Шаг 4/4 · FFmpeg собирает MP4 на телефоне…"
                val rendered = withContext(Dispatchers.IO) {
                    val out = File(context.cacheDir, "SHOHIN_\${System.currentTimeMillis()}.mp4")
                    FfmpegRenderEngine().render(input, out, edl, analysis.hasAudio)
                    out
                }
                status = "Сохраняем готовое видео в галерею…"
                val saved = withContext(Dispatchers.IO) { saveToGallery(context.contentResolver, rendered) }
                outputUri = saved
                status = "Готово! Извлечено кадров: \${analysis.frameCount}. Размер: \${analysis.width}×\${analysis.height}. Сегментов: \${edl.segments.size}. Видео сохранено в Movies/SHOHIN Studio."
                input.delete()
                rendered.delete()
            } catch (error: Exception) {
                status = "Не удалось завершить монтаж: \${error.message ?: "неизвестная ошибка"}"
            } finally {
                busy = false
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Ink, surface = Panel)) {
        Scaffold(containerColor = Ink, bottomBar = {
            NavigationBar(containerColor = Panel) {
                NavigationBarItem(page == 0, { page = 0 }, icon = { Icon(Icons.Default.Movie, null) }, label = { Text("Студия") })
                NavigationBarItem(page == 1, { page = 1 }, icon = { Icon(Icons.Default.Memory, null) }, label = { Text("Модели") })
                NavigationBarItem(page == 2, { page = 2 }, icon = { Icon(Icons.Default.Tune, null) }, label = { Text("Движки") })
            }
        }) { padding ->
            when (page) {
                0 -> StudioHome(Modifier.padding(padding), videoName, prompt, { prompt = it }, busy, status, outputUri, { picker.launch(arrayOf("video/*")) }, { startEditing() })
                1 -> ModelsPage(Modifier.padding(padding))
                else -> EnginesPage(Modifier.padding(padding))
            }
        }
    }
}

private fun saveToGallery(resolver: android.content.ContentResolver, file: File): Uri {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SHOHIN Studio")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Android не смог создать файл в галерее")
    try {
        resolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
            ?: error("Не удалось записать видео в галерею")
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    } catch (error: Exception) {
        resolver.delete(uri, null, null)
        throw error
    }
}

@Composable
private fun StudioHome(
    modifier: Modifier, videoName: String, prompt: String, onPrompt: (String) -> Unit,
    busy: Boolean, status: String, outputUri: Uri?, onPick: () -> Unit, onRun: () -> Unit
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("SHOHIN", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        Text("AI VIDEO STUDIO", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
        Text("Локальный видеомонтаж на телефоне", color = Muted)
        Spacer(Modifier.height(24.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp)) {
                Icon(Icons.Default.VideoLibrary, null, tint = Accent, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(10.dp))
                Text("Исходное видео", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(if (videoName.isBlank()) "Выбери видео на телефоне" else videoName, color = Muted, fontSize = 12.sp, maxLines = 2)
                Spacer(Modifier.height(14.dp))
                OutlinedButton(onClick = onPick, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Выбрать видео")
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("ЗАДАНИЕ ДЛЯ AI DIRECTOR", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = prompt, onValueChange = onPrompt, enabled = !busy, modifier = Modifier.fillMaxWidth(),
            minLines = 4, placeholder = { Text("Например: сделай динамичный ролик на 40 секунд…") }, shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(14.dp))
        Button(onClick = onRun, enabled = !busy && videoName.isNotBlank() && prompt.isNotBlank(), modifier = Modifier.fillMaxWidth().height(54.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Default.AutoAwesome, null)
            Spacer(Modifier.width(8.dp)); Text(if (busy) "Выполняется монтаж…" else "Запустить AI-монтаж")
        }
        Spacer(Modifier.height(12.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("СТАТУС ОБРАБОТКИ", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(status, color = Color.White, fontSize = 13.sp)
                if (busy) { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (outputUri != null) {
                    Spacer(Modifier.height(8.dp))
                    Text("Файл сохранён в Movies/SHOHIN Studio", color = Color(0xFF8DE0A7), fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("Реальная обработка", color = Color.White, fontWeight = FontWeight.Bold)
        Text("1. Android извлекает кадры. 2. Анализируются контраст, цвет, резкость и различия кадров. 3. Строится монтажный план EDL. 4. FFmpeg нарезает выбранные интервалы, соединяет их, кодирует MP4 и сохраняет исходное аудио, если оно есть.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Text("Честное ограничение: это первый работающий технический монтажёр. Он пока не понимает сюжет, эмоции и смысл речи. Для этого следующим этапом подключим локальные AI-модели.", color = Color(0xFFFFC46B), fontSize = 11.sp)
    }
}

@Composable
private fun ModelsPage(modifier: Modifier) {
    val models = listOf("AI Director" to "Локальная языковая модель • GGUF", "Speech Intelligence" to "Распознавание речи • Whisper", "Vision" to "Локальный анализ изображения", "Subtitle Engine" to "Тайминг и субтитры")
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("AI MODELS", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Text("Менеджер локальных моделей", color = Muted)
        Spacer(Modifier.height(12.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(16.dp)) {
                Icon(Icons.Default.CloudDownload, tint = Accent, contentDescription = null)
                Spacer(Modifier.height(8.dp))
                Text("Загрузка частями 40–50 МБ", fontWeight = FontWeight.Bold)
                Text("Пауза, продолжение, проверка SHA-256 и повтор только повреждённых частей.", color = Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        models.forEach { (name, detail) ->
            Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Memory, tint = Accent, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, fontWeight = FontWeight.Bold)
                        Text(detail, color = Muted, fontSize = 11.sp)
                        Text("Модель пока не подключена", color = Color(0xFFFFC46B), fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun EnginesPage(modifier: Modifier) {
    val engines = listOf(
        "Frame Extractor" to "MediaMetadataRetriever • подключён",
        "Visual Analyzer" to "Контраст, цвет, резкость, отличие кадров • подключён",
        "EDL Planner" to "Монтажный план по визуальным оценкам • подключён",
        "FFmpeg Renderer" to "Нарезка, соединение, H.264/AAC, MP4 • подключён",
        "AI Director" to "Пока парсер промтов и алгоритм, без LLM",
        "Speech Intelligence" to "Локальная транскрипция — следующий этап",
        "Subtitle Engine" to "Субтитры — следующий этап",
        "AI Revision" to "Повторное редактирование — следующий этап"
    )
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("ENGINE ROOM", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Text("Статус реальных движков", color = Muted)
        Spacer(Modifier.height(16.dp))
        engines.forEach { (name, detail) ->
            Card(Modifier.fillMaxWidth().padding(bottom = 9.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SettingsSuggest, tint = Accent, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text(name, fontWeight = FontWeight.Bold); Text(detail, color = Muted, fontSize = 11.sp) }
                }
            }
        }
    }
}
