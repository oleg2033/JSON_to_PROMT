package com.example.jsontopromt

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class PromptBuilderActivity : AppCompatActivity() {

    private val SFW_SUFFIX = ", professional child photography, editorial style, safe for work (SFW), soft natural color grading, high quality, anatomically correct hands, five fingers"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_prompt_builder)

        val ctx = this

        val etOptics = findViewById<EditText>(R.id.etOptics)
        val etLight = findViewById<EditText>(R.id.etLight)
        val etAngle = findViewById<EditText>(R.id.etAngle)
        val etFraming = findViewById<EditText>(R.id.etFraming)
        val etWho = findViewById<EditText>(R.id.etWho)
        val etClothes = findViewById<EditText>(R.id.etClothes)
        val etPose = findViewById<EditText>(R.id.etPose)
        val etBackground = findViewById<EditText>(R.id.etBackground)
        val btnGenerate = findViewById<Button>(R.id.btnGeneratePrompt)

        // ВСТАВЛЯЕМ ПОЗУ ИЗ ХОЛДЕРА, ЕСЛИ ОНА ЕСТЬ
        if (PromptDataHolder.poseDescription.isNotBlank()) {
            etPose.setText(PromptDataHolder.poseDescription)
        }

        btnGenerate.setOnClickListener {
            val blocks = listOf(
                etFraming.text.toString().trim(),
                etAngle.text.toString().trim(),
                etPose.text.toString().trim(),
                etWho.text.toString().trim(),
                etClothes.text.toString().trim(),
                etBackground.text.toString().trim(),
                etLight.text.toString().trim(),
                etOptics.text.toString().trim()
            ).filter { it.isNotBlank() }

            if (blocks.isEmpty()) {
                Toast.makeText(ctx, "Заполните хотя бы одно поле!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            btnGenerate.isEnabled = false
            btnGenerate.text = "Переводим..."

            CoroutineScope(Dispatchers.IO).launch {
                val joinedRu = blocks.joinToString(" ||| ")
                val translatedJoined = translateBatch(joinedRu)
                val enBlocks = translatedJoined.split("|||").map { it.trim() }.filter { it.isNotEmpty() }

                withContext(Dispatchers.Main) {
                    btnGenerate.isEnabled = true
                    btnGenerate.text = "Сгенерировать и перевести промт"

                    if (enBlocks.isEmpty()) {
                        Toast.makeText(ctx, "Ошибка перевода", Toast.LENGTH_LONG).show()
                        return@withContext
                    }

                    val finalPrompt = enBlocks.joinToString(", ") + SFW_SUFFIX
                    showResultDialog(finalPrompt)
                }
            }
        }
    }

    private fun translateBatch(text: String): String {
        if (text.isBlank()) return ""
        
        val blocks = text.split("|||").map { it.trim() }.filter { it.isNotEmpty() }
        val translatedBlocks = mutableListOf<String>()

        for (block in blocks) {
            if (block.length < 400) {
                translatedBlocks.add(translateSingleBlock(block))
            } else {
                val chunks = block.chunked(400)
                val translatedChunks = chunks.map { translateSingleBlock(it) }
                translatedBlocks.add(translatedChunks.joinToString(" "))
            }
        }

        return translatedBlocks.joinToString(", ")
    }

    private fun translateSingleBlock(text: String): String {
        if (text.isBlank()) return ""
        val hasCyrillic = text.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }
        if (!hasCyrillic) return text

        try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = URL("https://api.mymemory.translated.net/get?q=$encoded&langpair=ru|en")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            val resp = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(resp)
            val t = json.optJSONObject("responseData")?.optString("translatedText")
            if (!t.isNullOrBlank() && !t.contains("MYMEMORY WARNING") && !t.contains("QUERY LENGTH LIMIT")) {
                return t
            }
        } catch (_: Exception) {}

        try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = URL("https://lingva.ml/api/v1/ru/en/$encoded")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            val resp = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(resp)
            val t = json.optString("translation")
            if (!t.isNullOrBlank()) return t
        } catch (_: Exception) {}

        return text
    }

    private fun showResultDialog(prompt: String) {
        AlertDialog.Builder(this)
            .setTitle("Ваш промт")
            .setMessage(prompt)
            .setPositiveButton("Копировать") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Prompt", prompt))
                Toast.makeText(this, "Промт скопирован!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }
}
