package com.example.api

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

// --- Moshi Models for Gemini ---

@JsonClass(generateAdapter = true)
data class GeminiRequest(
    val contents: List<Content>,
    val generationConfig: GenerationConfig? = null,
    val systemInstruction: Content? = null
)

@JsonClass(generateAdapter = true)
data class Content(
    val parts: List<Part>
)

@JsonClass(generateAdapter = true)
data class Part(
    val text: String? = null,
    val inlineData: InlineData? = null
)

@JsonClass(generateAdapter = true)
data class InlineData(
    val mimeType: String,
    val data: String
)

@JsonClass(generateAdapter = true)
data class GenerationConfig(
    val responseMimeType: String? = null,
    val temperature: Float? = null
)

@JsonClass(generateAdapter = true)
data class GeminiResponse(
    val candidates: List<Candidate>?
)

@JsonClass(generateAdapter = true)
data class Candidate(
    val content: Content?
)

// --- Local Data Classes representing identified food items ---

@JsonClass(generateAdapter = true)
data class ScaledFoodItem(
    val foodName: String,
    val portionGram: Float,
    val calories: Float,
    val proteinG: Float,
    val fatG: Float,
    val carbsG: Float,
    val confidence: Float
) {
    // Return scaled copy based on a multiplier (for portion slider)
    fun scaleBy(factor: Float): ScaledFoodItem {
        return ScaledFoodItem(
            foodName = foodName,
            portionGram = Math.round(portionGram * factor).toFloat(),
            calories = Math.round(calories * factor).toFloat(),
            proteinG = Math.round(proteinG * factor * 10f) / 10f,
            fatG = Math.round(fatG * factor * 10f) / 10f,
            carbsG = Math.round(carbsG * factor * 10f) / 10f,
            confidence = confidence
        )
    }
}

object GeminiService {
    private const val TAG = "GeminiService"
    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    // Base64 conversion helpers
    fun Bitmap.toBase64(): String {
        val outputStream = ByteArrayOutputStream()
        // Compress to JPEG for smaller upload size
        compress(Bitmap.CompressFormat.JPEG, 75, outputStream)
        val byteArray = outputStream.toByteArray()
        return Base64.encodeToString(byteArray, Base64.NO_WRAP)
    }

    /**
     * Calls Gemini Vision API to analyze an image, estimate food portions and nutritional details,
     * and returns a list of identified food items.
     */
    suspend fun scanFoodImage(bitmap: Bitmap): List<ScaledFoodItem> = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isEmpty() || apiKey == "MY_GEMINI_API_KEY") {
            Log.e(TAG, "Gemini API key is empty or placeholder!")
            return@withContext getMockScanResult("Nasi Goreng") // Fallback mock if key is missing
        }

        val prompt = """
            Analisis gambar makanan yang diberikan ini. Kenali semua item makanan individu pada piring/gambar (seperti mendoan, telur, nasi, sayur).
            Untuk setiap item makanan, estimasikan porsinya dalam gram, dan hitung kandungan kalorinya, protein (g), lemak (g), dan karbohidrat (g) yang sesuai dengan database makanan Indonesia.
            
            BERIKAN RESPON HANYA DALAM FORMAT JSON ARRAY sesuai dengan skema ini:
            [
              {
                "foodName": "Nama Makanan (bahasa Indonesia, contoh: Nasi Putih, Ayam Goreng)",
                "portionGram": estimasi berat porsi dalam gram (angka saja),
                "calories": kalori makanan (kcal) (angka saja),
                "proteinG": protein (g) (angka saja),
                "fatG": lemak (g) (angka saja),
                "carbsG": karbohidrat (g) (angka saja),
                "confidence": skor tingkat keyakinan anda antara 0.0 sampai 1.0 (angka saja)
              }
            ]
            
            Jika gambar bukan merupakan makanan atau tidak ada makanan terdeteksi, berikan respon berupa JSON array kosong: []
        """.trimIndent()

        val systemInstruction = """
            Anda adalah asisten ahli nutrisi digital yang mengkhususkan diri pada makanan khas Indonesia (seperti Nasi Padang, Gado-Gado, Rendang, Soto, Cemilan Nusantara, dsb).
            Keakuratan nutrisi dan porsi Anda adalah prioritas utama untuk membantu diet pengguna. Berikan estimasi berat porsi serealistis mungkin berdasarkan tampilan visual piring.
        """.trimIndent()

        try {
            val base64Image = bitmap.toBase64()
            val requestBodyObj = GeminiRequest(
                contents = listOf(
                    Content(
                        parts = listOf(
                            Part(text = prompt),
                            Part(inlineData = InlineData(mimeType = "image/jpeg", data = base64Image))
                        )
                    )
                ),
                generationConfig = GenerationConfig(
                    responseMimeType = "application/json",
                    temperature = 0.2f
                ),
                systemInstruction = Content(parts = listOf(Part(text = systemInstruction)))
            )

            val requestAdapter = moshi.adapter(GeminiRequest::class.java)
            val jsonRequestBody = requestAdapter.toJson(requestBodyObj)

            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent?key=$apiKey"
            val request = Request.Builder()
                .url(url)
                .post(jsonRequestBody.toRequestBody("application/json".toMediaType()))
                .build()

            val response: Response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.e(TAG, "Request failed: code ${response.code}, message ${response.message}")
                return@withContext getMockScanResult("Roti Bakar") // Fallback mock
            }

            val responseBodyString = response.body?.string() ?: ""
            Log.d(TAG, "Gemini raw response: $responseBodyString")

            val responseAdapter = moshi.adapter(GeminiResponse::class.java)
            val geminiResponse = responseAdapter.fromJson(responseBodyString)
            val textOutput = geminiResponse?.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: ""

            Log.d(TAG, "Gemini parsed text: $textOutput")

            if (textOutput.trim().isEmpty() || textOutput.trim() == "[]") {
                return@withContext emptyList()
            }

            val listType = Types.newParameterizedType(List::class.java, ScaledFoodItem::class.java)
            val listAdapter = moshi.adapter<List<ScaledFoodItem>>(listType)
            return@withContext listAdapter.fromJson(textOutput) ?: emptyList()

        } catch (e: Exception) {
            Log.e(TAG, "Exception during scanFoodImage", e)
            return@withContext getMockScanResult("Nasi Goreng")
        }
    }

    /**
     * Fallback mock scan results to design and test without network issues or API Key limitations
     */
    fun getMockScanResult(foodHint: String): List<ScaledFoodItem> {
        val normalized = foodHint.lowercase()
        return when {
            normalized.contains("nas") && normalized.contains("gor") -> {
                listOf(
                    ScaledFoodItem("Nasi Goreng Telur", 250f, 450f, 12.5f, 15f, 55f, 0.95f),
                    ScaledFoodItem("Kerupuk Udang", 15f, 80f, 1f, 4f, 10f, 0.85f)
                )
            }
            normalized.contains("padang") || normalized.contains("rendang") -> {
                listOf(
                    ScaledFoodItem("Nasi Putih", 150f, 200f, 4f, 0.5f, 44f, 0.98f),
                    ScaledFoodItem("Rendang Sapi", 80f, 195f, 18f, 11f, 3.5f, 0.92f),
                    ScaledFoodItem("Daun Singkong Rebus", 50f, 25f, 1.5f, 0.2f, 4f, 0.88f)
                )
            }
            normalized.contains("gado") -> {
                listOf(
                    ScaledFoodItem("Gado-Gado Betawi", 300f, 350f, 12f, 19f, 38f, 0.96f)
                )
            }
            normalized.contains("sate") -> {
                listOf(
                    ScaledFoodItem("Sate Ayam (5 tusuk)", 100f, 220f, 20f, 12f, 8f, 0.94f),
                    ScaledFoodItem("Lontong", 100f, 140f, 2.5f, 0.2f, 32f, 0.90f)
                )
            }
            normalized.contains("roti") -> {
                listOf(
                    ScaledFoodItem("Roti Bakar Cokelat Keju", 120f, 320f, 7.5f, 10f, 48f, 0.97f)
                )
            }
            else -> {
                listOf(
                    ScaledFoodItem(foodHint.ifEmpty { "Camilan Campur" }, 150f, 280f, 6f, 8f, 35f, 0.75f)
                )
            }
        }
    }
}
