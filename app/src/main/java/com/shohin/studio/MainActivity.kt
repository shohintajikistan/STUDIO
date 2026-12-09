package com.shohin.studio

import android.net.Uri
import android.os.Bundle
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    var page by remember { mutableIntStateOf(0) }
    var selectedVideo by remember { mutableStateOf<Uri?>(null) }
    var videoName by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedVideo = uri
            videoName = uri.lastPathSegment ?: "Видео выбрано"
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Ink, surface = Panel)) {
        Scaffold(
            containerColor = Ink,
            bottomBar = {
                NavigationBar(containerColor = Panel) {
                    NavigationBarItem(page == 0, { page = 0 }, icon = { Icon(Icons.Default.Movie, null) }, label = { Text("Студия") })
                    NavigationBarItem(page == 1, { page = 1 }, icon = { Icon(Icons.Default.Memory, null) }, label = { Text("Модели") })
                    NavigationBarItem(page == 2, { page = 2 }, icon = { Icon(Icons.Default.Tune, null) }, label = { Text("Движки") })
                }
            }
        ) { padding ->
            when (page) {
                0 -> StudioHome(Modifier.padding(padding), videoName, prompt, { prompt = it }, { picker.launch(arrayOf("video/*")) })
                1 -> ModelsPage(Modifier.padding(padding))
                else -> EnginesPage(Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun StudioHome(modifier: Modifier, videoName: String, prompt: String, onPrompt: (String) -> Unit, onPick: () -> Unit) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("SHOHIN", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        Text("AI VIDEO STUDIO", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
        Text("Твой локальный AI-монтажёр", color = Muted)
        Spacer(Modifier.height(24.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp)) {
                Icon(Icons.Default.VideoLibrary, null, tint = Accent, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(10.dp))
                Text("Исходное видео", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(if (videoName.isBlank()) "Выбери видео на телефоне" else videoName, color = Muted, fontSize = 12.sp, maxLines = 2)
                Spacer(Modifier.height(14.dp))
                OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Выбрать видео")
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("ЗАДАНИЕ ДЛЯ AI DIRECTOR", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = prompt, onValueChange = onPrompt, modifier = Modifier.fillMaxWidth(),
            minLines = 4, placeholder = { Text("Например: создай динамичный ролик на 40 секунд, начни с самого сильного момента...") },
            shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(14.dp))
        Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(54.dp)) {
            Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("AI-монтаж — подключается")
        }
        Text("Это начальный интерфейс. Анализ и рендеринг включим после интеграции реальных локальных движков.", color = Muted, fontSize = 11.sp)
        Spacer(Modifier.height(22.dp))
        Text("ПОСЛЕ ПЕРВОГО МОНТАЖА", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Попроси изменить начало, убрать скучные сцены, ускорить темп, усилить эмоции или сменить музыку. AI Director обновит монтажный план и повторно соберёт видео.", color = Color.White, fontSize = 14.sp)
    }
}

@Composable
private fun ModelsPage(modifier: Modifier) {
    val models = listOf("AI Director" to "Локальная языковая модель • GGUF", "Speech Intelligence" to "Распознавание речи • whisper.cpp", "Vision" to "Анализ кадров • MediaPipe", "Subtitle Engine" to "Тайминг и генерация субтитров")
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("AI MODELS", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Text("Менеджер локальных моделей", color = Muted)
        Spacer(Modifier.height(12.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(16.dp)) {
                Icon(Icons.Default.CloudDownload, tint = Accent, contentDescription = null)
                Spacer(Modifier.height(8.dp))
                Text("Загрузка частями 40–50 МБ", fontWeight = FontWeight.Bold)
                Text("Пауза, продолжение, проверка SHA-256 и повтор только повреждённых частей. Модель объединяется после полной проверки.", color = Muted, fontSize = 12.sp)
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
                        Text("Источник и контрольная сумма ещё не закреплены", color = Color(0xFFFFC46B), fontSize = 10.sp)
                    }
                    Text("Не загружена", color = Muted, fontSize = 10.sp)
                }
            }
        }
        Text("Загрузки пока отключены: сначала закрепляем проверенные версии, лицензии, официальные источники и SHA-256.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun EnginesPage(modifier: Modifier) {
    val engines = listOf("AI Director" to "Понимание промта и монтажный план", "Video Intelligence" to "Выбор ключевых кадров и анализ сцен",
        "Speech Intelligence" to "Локальная транскрипция", "Smart Editing" to "Нарезка, темп и структура ролика",
        "FFmpeg Renderer" to "Сборка MP4 и аудио", "Color & Effects" to "Цвет, переходы и GPU-эффекты",
        "Subtitle Engine" to "Субтитры и синхронизация", "AI Revision" to "Изменение готового монтажа по промту")
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("ENGINE ROOM", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Text("Архитектура локальной студии", color = Muted)
        Spacer(Modifier.height(16.dp))
        engines.forEach { (name, detail) ->
            Card(Modifier.fillMaxWidth().padding(bottom = 9.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SettingsSuggest, tint = Accent, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text(name, fontWeight = FontWeight.Bold); Text(detail, color = Muted, fontSize = 11.sp) }
                    Text("План", color = Muted, fontSize = 10.sp)
                }
            }
        }
    }
}
