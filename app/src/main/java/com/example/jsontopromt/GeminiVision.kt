package com.example.jsontopromt

import android.content.Context
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object GeminiVision {
    private const val API_URL = "https://openrouter.ai/api/v1/chat/completions"
    private const val PREFS_NAME = "app_settings"
    private const val KEY_API = "openrouter_api_key"

    // Метод для получения ключа из настроек
    fun getApiKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_API, "") ?: ""
    }

    // Метод для сохранения ключа
    fun saveApiKey(context: Context, apiKey: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_API, apiKey).apply()
    }

    suspend fun analyzePose(context: Context, imageUri: Uri, skeletonContext: String? = null): String = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext "Ошибка: API ключ не установлен. Нажмите и удерживайте текст на экране, чтобы ввести ключ."
        }

        try {
            val inputStream = context.contentResolver.openInputStream(imageUri)
            val bytes = inputStream?.readBytes() ?: return@withContext "Ошибка чтения файла"
            inputStream.close()
            val base64Image = Base64.encodeToString(bytes, Base64.NO_WRAP)

            val extraInfo = if (!skeletonContext.isNullOrBlank()) {
                "\n\nHere is the precise skeleton data (coordinates) of the main person. Use it to be 100% accurate about limb directions: \n$skeletonContext"
            } else ""

            val promptText = """
                You are an expert prompt engineer for Midjourney. 
                Look at the image and describe the person's pose.
                $extraInfo
                If there are multiple people, describe the group dynamic (e.g., wrestling, piling).
                Do not describe clothes, background, or lighting. ONLY POSE.
                Answer in English. Keep it short (max 3 sentences).
            """.trimIndent()

            val jsonBody = JSONObject().apply {
                put("model", "nvidia/nemotron-3.5-super-vl:free")
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", JSONArray().apply {
                            put(JSONObject().apply {
                                put("type", "text")
                                put("text", promptText)
                            })
                            put(JSONObject().apply {
                                put("type", "image_url")
                                put("image_url", JSONObject().apply {
                                    put("url", "data:image/jpeg;base64,$base64Image")
                                })
                            })
                        })
                    })
                })
            }

            val client = OkHttpClient.Builder()
                .connectTimeout(60, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()

            val request = Request.Builder()
                .url(API_URL)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                // OpenRouter рекомендует добавлять эти заголовки для идентификации
                .addHeader("HTTP-Referer", "https://github.com/oleg2033/JSON_to_PROMT")
                .addHeader("X-Title", "JSON to Prompt")
                .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()

            if (!response.isSuccessful) {
                return@withContext "Ошибка API: ${response.code} \n $responseBody"
            }

            val jsonResponse = JSONObject(responseBody)
            val content = jsonResponse.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")

            return@withContext content.trim()

        } catch (e: Exception) {
            return@withContext "Ошибка: ${e.message}"
        }
    }
}
