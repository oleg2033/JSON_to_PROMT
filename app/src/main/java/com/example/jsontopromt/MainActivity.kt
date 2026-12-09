package com.example.jsontopromt

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.*

class MainActivity : AppCompatActivity() {

    private lateinit var resultTextView: TextView
    private lateinit var btnInsertToPrompt: Button
    private var currentPoseText: String = ""

    private val poseOptions = PoseDetectorOptions.Builder()
        .setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE)
        .build()
    private val poseDetector = PoseDetection.getClient(poseOptions)

    // 1. Обработчик OpenPose JSON
    private val getOpenPoseContent = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            try {
                val jsonString = contentResolver.openInputStream(it)?.bufferedReader()?.use { reader -> reader.readText() }
                if (jsonString != null) {
                    val result = describePoseFromOpenPose(jsonString)
                    updateResult(result)
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Ошибка чтения файла: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // 2. Обработчик ФОТО (с ИИ)
    private val getPhotoContent = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            val imageUri = it 
            resultTextView.text = "Анализируем фото (ИИ + скелет)..."
            btnInsertToPrompt.visibility = View.GONE

            try {
                val inputImage = InputImage.fromFilePath(this, imageUri)
                poseDetector.process(inputImage)
                    .addOnSuccessListener { pose ->
                        val skeletonText = describePoseFromMlKit(pose)
                        CoroutineScope(Dispatchers.Main).launch {
                            val aiText = GeminiVision.analyzePose(this@MainActivity, imageUri, skeletonText)
                            updateResult(aiText)
                        }
                    }
                    .addOnFailureListener { e ->
                        CoroutineScope(Dispatchers.Main).launch {
                            val aiText = GeminiVision.analyzePose(this@MainActivity, imageUri, null)
                            updateResult(aiText)
                        }
                    }
            } catch (e: Exception) {
                Toast.makeText(this, "Ошибка загрузки: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        
        resultTextView = findViewById(R.id.resultTextView)
        btnInsertToPrompt = findViewById(R.id.btnInsertToPrompt)

        if (GeminiVision.getApiKey(this).isBlank()) {
            showApiKeyDialog()
        }

        // 3. Привязка кнопки OpenPose
        findViewById<Button>(R.id.btnPickOpenPose).setOnClickListener { 
            getOpenPoseContent.launch("*/*") 
        }

        findViewById<Button>(R.id.btnPickPhoto).setOnClickListener { 
            getPhotoContent.launch("image/*") 
        }

        findViewById<Button>(R.id.btnBuildPrompt).setOnClickListener {
            PromptDataHolder.poseDescription = ""
            startActivity(Intent(this, PromptBuilderActivity::class.java))
        }

        btnInsertToPrompt.setOnClickListener {
            if (currentPoseText.isNotBlank()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Pose Description", currentPoseText)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, "Поза скопирована в буфер!", Toast.LENGTH_SHORT).show()

                PromptDataHolder.poseDescription = currentPoseText
                startActivity(Intent(this, PromptBuilderActivity::class.java))
            } else {
                Toast.makeText(this, "Сначала распознайте позу!", Toast.LENGTH_SHORT).show()
            }
        }
        
        resultTextView.setOnLongClickListener {
            showApiKeyDialog()
            true
        }
    }

    private fun showApiKeyDialog() {
        val input = EditText(this)
        input.hint = "sk-or-v1-..."
        input.setText(GeminiVision.getApiKey(this))

        AlertDialog.Builder(this)
            .setTitle("API Ключ OpenRouter")
            .setMessage("Для работы ИИ нужен бесплатный ключ с openrouter.ai. Вставьте его ниже:")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val newKey = input.text.toString().trim()
                if (newKey.startsWith("sk-or-v1-")) {
                    GeminiVision.saveApiKey(this, newKey)
                    Toast.makeText(this, "Ключ сохранен!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Неверный формат. Ключ должен начинаться с sk-or-v1-", Toast.LENGTH_LONG).show()
                }
            }
            .setCancelable(false)
            .show()
    }

    private fun updateResult(text: String) {
        currentPoseText = text
        resultTextView.text = text
        btnInsertToPrompt.visibility = View.VISIBLE
    }

    // --- ЛОГИКА ML KIT (ФОТО) ---
    private fun describePoseFromMlKit(pose: Pose): String {
        fun getPt(l: Int): Pair<Float, Float>? = pose.getPoseLandmark(l)?.let { Pair(it.position.x, it.position.y) }
        
        val nose = getPt(PoseLandmark.NOSE)
        val lSho = getPt(PoseLandmark.LEFT_SHOULDER); val rSho = getPt(PoseLandmark.RIGHT_SHOULDER)
        val lElb = getPt(PoseLandmark.LEFT_ELBOW); val rElb = getPt(PoseLandmark.RIGHT_ELBOW)
        val lWri = getPt(PoseLandmark.LEFT_WRIST); val rWri = getPt(PoseLandmark.RIGHT_WRIST)
        val lHip = getPt(PoseLandmark.LEFT_HIP); val rHip = getPt(PoseLandmark.RIGHT_HIP)
        val lKne = getPt(PoseLandmark.LEFT_KNEE); val rKne = getPt(PoseLandmark.RIGHT_KNEE)
        val lAnk = getPt(PoseLandmark.LEFT_ANKLE); val rAnk = getPt(PoseLandmark.RIGHT_ANKLE)

        if (lHip == null || rHip == null || lSho == null || rSho == null) return ""

        val hipY = (lHip.second + rHip.second) / 2
        val kneeY = (lKne?.second ?: 0f + (rKne?.second ?: 0f)) / 2
        val shoY = (lSho.second + rSho.second) / 2
        val ankleY = (lAnk?.second ?: 0f + (rAnk?.second ?: 0f)) / 2

        val isSitting = hipY > shoY && kneeY > hipY && ankleY > kneeY
        val feetUp = (lAnk?.second ?: 0f) < hipY || (rAnk?.second ?: 0f) < hipY

        val parts = mutableListOf<String>()
        if (isSitting) parts.add("Person is sitting")
        else if (feetUp) parts.add("Person is upside down or lying with feet up")
        else parts.add("Person is standing")

        fun armText(name: String, sho: Pair<Float, Float>?, elb: Pair<Float, Float>?, wri: Pair<Float, Float>?) {
            if (sho == null || elb == null || wri == null) return
            val ang = getAngle(sho, elb, wri) ?: return
            if (ang > 150) parts.add("$name is straight")
            else if (ang < 90) parts.add("$name is strongly bent")
            else parts.add("$name is bent")
        }
        armText("Left arm", lSho, lElb, lWri)
        armText("Right arm", rSho, rElb, rWri)

        fun legText(name: String, hip: Pair<Float, Float>?, kne: Pair<Float, Float>?, ank: Pair<Float, Float>?) {
            if (hip == null || kne == null || ank == null) return
            val ang = getAngle(hip, kne, ank) ?: return
            if (ang > 150) parts.add("$name is straight")
            else if (ang < 90) parts.add("$name is strongly bent")
            else parts.add("$name is bent")
        }
        legText("Left leg", lHip, lKne, lAnk)
        legText("Right leg", rHip, rKne, rAnk)

        return parts.joinToString(", ")
    }

    // --- ЛОГИКА OPENPOSE JSON ---
    private fun describePoseFromOpenPose(jsonString: String): String {
        try {
            val root = JSONObject(jsonString)
            val people = root.optJSONArray("people") ?: return "Ошибка: Не найден массив 'people'. Это не файл OpenPose."
            if (people.length() == 0) return "Ошибка: OpenPose не нашел людей на изображении."
            
            val person = people.getJSONObject(0)
            val keypoints = person.getJSONArray("pose_keypoints_2d")
            
            // OpenPose: x,y,conf. Индексы COCO.
            fun getPt(index: Int): Pair<Float, Float>? {
                val x = keypoints.getDouble(index * 3).toFloat()
                val y = keypoints.getDouble(index * 3 + 1).toFloat()
                val conf = keypoints.getDouble(index * 3 + 2).toFloat()
                return if (conf > 0.1f) Pair(x, y) else null
            }

            val nose = getPt(0)
            val rSho = getPt(2); val rElb = getPt(3); val rWri = getPt(4)
            val lSho = getPt(5); val lElb = getPt(6); val lWri = getPt(7)
            val rHip = getPt(9); val rKne = getPt(10); val rAnk = getPt(11)
            val lHip = getPt(12); val lKne = getPt(13); val lAnk = getPt(14)

            // Используем ту же логику, что и для ML Kit
            return buildString { 
                appendLine("Поза (OpenPose):")
                appendLine(buildOpenPoseDescription(nose, lSho, rSho, lElb, rElb, lWri, rWri, lHip, rHip, lKne, rKne, lAnk, rAnk))
            }
            
        } catch (e: Exception) { 
            return "Ошибка парсинга OpenPose JSON: ${e.message}" 
        }
    }

    private fun buildOpenPoseDescription(
        nose: Pair<Float, Float>?,
        lSho: Pair<Float, Float>?, rSho: Pair<Float, Float>?,
        lElb: Pair<Float, Float>?, rElb: Pair<Float, Float>?,
        lWri: Pair<Float, Float>?, rWri: Pair<Float, Float>?,
        lHip: Pair<Float, Float>?, rHip: Pair<Float, Float>?,
        lKne: Pair<Float, Float>?, rKne: Pair<Float, Float>?,
        lAnk: Pair<Float, Float>?, rAnk: Pair<Float, Float>?
    ): String {
        if (lHip == null || rHip == null || lSho == null || rSho == null) return "Не удалось выделить ключевые точки."

        val hipY = (lHip.second + rHip.second) / 2
        val shoY = (lSho.second + rSho.second) / 2
        
        val isHorizontal = abs(lHip.first - rHip.first) > abs(hipY - shoY) * 1.5
        val isInverted = nose != null && nose.second > hipY + 20
        
        val parts = mutableListOf<String>()
        when {
            isInverted -> parts.add("Person is upside down")
            isHorizontal -> parts.add("Person is lying horizontally")
            else -> {
                val kneeAngle = if (lKne != null && lAnk != null) getAngle(lHip, lKne, lAnk) else null
                if (kneeAngle != null && kneeAngle < 120) parts.add("Person is sitting") 
                else parts.add("Person is standing")
            }
        }

        fun armText(name: String, sho: Pair<Float, Float>?, elb: Pair<Float, Float>?, wri: Pair<Float, Float>?) {
            if (sho == null || elb == null || wri == null) return
            val ang = getAngle(sho, elb, wri) ?: return
            if (ang > 150) parts.add("$name is straight")
            else if (ang < 90) parts.add("$name is strongly bent")
            else parts.add("$name is bent")
        }
        armText("Left arm", lSho, lElb, lWri)
        armText("Right arm", rSho, rElb, rWri)

        fun legText(name: String, hip: Pair<Float, Float>?, kne: Pair<Float, Float>?, ank: Pair<Float, Float>?) {
            if (hip == null || kne == null || ank == null) return
            val ang = getAngle(hip, kne, ank) ?: return
            if (ang > 150) parts.add("$name is straight")
            else if (ang < 90) parts.add("$name is strongly bent")
            else parts.add("$name is bent")
        }
        legText("Left leg", lHip, lKne, lAnk)
        legText("Right leg", rHip, rKne, rAnk)

        return parts.joinToString(", ")
    }

    private fun getAngle(p1: Pair<Float, Float>, p2: Pair<Float, Float>, p3: Pair<Float, Float>): Int? {
        val v1 = Pair(p1.first - p2.first, p1.second - p2.second)
        val v2 = Pair(p3.first - p2.first, p3.second - p2.second)
        val dot = v1.first * v2.first + v1.second * v2.second
        val n1 = hypot(v1.first.toDouble(), v1.second.toDouble()).toFloat()
        val n2 = hypot(v2.first.toDouble(), v2.second.toDouble()).toFloat()
        if (n1 == 0f || n2 == 0f) return null
        return Math.toDegrees(acos((dot / (n1 * n2)).coerceIn(-1f, 1f).toDouble())).roundToInt()
    }
}
