@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import coil.compose.AsyncImage
import com.example.api.GeminiService
import com.example.api.ScaledFoodItem
import com.example.data.AppDatabase
import com.example.data.CalTrackRepository
import com.example.data.FoodEntry
import com.example.data.UserProfile
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.*

// --- Color Constants aligned with Geometric Balance (Material 3) ---
object CalTrackColors {
    val DeepSlate = Color(0xFFF4F6F9)     // Soft modern off-white background
    val CardSlate = Color(0xFFFFFFFF)     // Clean white cards
    val AccentGreen = Color(0xFF139FF8)   // Stunning Sky Blue highlight & active indicator
    val LightGreen = Color(0xFFE0F2FE)    // Sleek Baby Blue layout active element background
    val TextWhite = Color(0xFF1E293B)     // Rich slate dark charcoal primary text
    val TextMuted = Color(0xFF64748B)     // Cool steel grey secondary text
    val CalorieGold = Color(0xFFFA5D3B)   // Vibrant hot Coral Orange highlight theme
    val ProteinCyan = Color(0xFF0EA5E9)   // Sky blue protein tracking color
    val FatOrange = Color(0xFFEA580C)     // Clean deep orange fat tracking color
    val CarbsPink = Color(0xFFDB2777)     // Vibrant raspberry pink carbs tracking color
}

// --- Navigation Routes ---
object CalTrackRoutes {
    const val ONBOARDING = "onboarding"
    const val DASHBOARD = "dashboard"
    const val SCAN = "scan"
    const val LOG = "log"
    const val REPORT = "report"
    const val PROFILE = "profile"
    const val SEARCH = "search"
}

// --- ViewModel ---
class CalTrackViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: CalTrackRepository
    val profileState: StateFlow<UserProfile>
    val allEntriesState: StateFlow<List<FoodEntry>>
    val todayEntriesState: StateFlow<List<FoodEntry>>

    // Water tracker (Persisted in run-time/UI, can reset daily)
    var todayWaterCups by mutableStateOf(0)
    var todaySteps by mutableStateOf(3500)
    var stepTarget by mutableStateOf(6000)
    var todayExerciseCalories by mutableStateOf(400)
    var todayExerciseDurationMin by mutableStateOf(120)

    // Scanning screen states
    var selectedPhotoUri by mutableStateOf<Uri?>(null)
    var selectedFoodTemplate by mutableStateOf<FoodTemplate?>(null)
    var isScanning by mutableStateOf(false)
    var detectedItems = mutableStateListOf<ScaledFoodItem>()
    var scanErrorMessage by mutableStateOf<String?>(null)

    init {
        val database = AppDatabase.getDatabase(application)
        repository = CalTrackRepository(database)

        profileState = repository.profileFlow
            .filterNotNull()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = UserProfile()
            )

        allEntriesState = repository.allEntriesFlow
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

        // Reactively filter today's entries
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val startOfDay = calendar.timeInMillis
        val endOfDay = startOfDay + 24 * 60 * 60 * 1000 - 1

        todayEntriesState = repository.getEntriesForDay(startOfDay, endOfDay)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )
    }

    // Onboarding saving helper
    fun saveProfile(
        weight: Float,
        height: Float,
        age: Int,
        gender: String,
        activityLevel: String,
        goal: String,
        onComplete: () -> Unit
    ) {
        viewModelScope.launch {
            // Standard Harris-Benedict BMR Formula
            val bmr = if (gender == "Laki-laki") {
                88.362f + (13.397f * weight) + (4.799f * height) - (5.677f * age)
            } else {
                447.593f + (9.247f * weight) + (3.098f * height) - (4.330f * age)
            }

            // TDEE Factor
            val factor = when (activityLevel) {
                "Sangat Jarang (Sedentary)" -> 1.2f
                "Sering Duduk" -> 1.375f
                "Cukup Aktif" -> 1.55f
                "Sangat Aktif" -> 1.725f
                else -> 1.4f
            }
            val tdee = bmr * factor

            // Goals adjustment
            val calorieTarget = when (goal) {
                "Shed Weight (Cutting)" -> tdee - 450f
                "Put on Muscle (Bulking)" -> tdee + 300f
                else -> tdee
            }

            // Macros distribution
            val proteinTarget = weight * 1.8f // 1.8g per kg bodyweight
            val fatTarget = (calorieTarget * 0.25f) / 9f // 25% of calories
            val carbsTarget = (calorieTarget - (proteinTarget * 4f) - (fatTarget * 9f)) / 4f

            val newProfile = UserProfile(
                id = 1,
                weight = weight,
                height = height,
                age = age,
                gender = gender,
                activityLevel = activityLevel,
                calorieTarget = calorieTarget,
                proteinTarget = proteinTarget,
                fatTarget = fatTarget,
                carbsTarget = carbsTarget,
                onboarded = true
            )

            repository.saveProfile(newProfile)
            onComplete()
        }
    }

    // Perform food scan with real bitmap
    fun analyzeImage(bitmap: Bitmap) {
        isScanning = true
        scanErrorMessage = null
        detectedItems.clear()

        viewModelScope.launch {
            try {
                val results = GeminiService.scanFoodImage(bitmap)
                if (results.isEmpty()) {
                    scanErrorMessage = "AI tidak mendeteksi makanan yang jelas. Mohon ganti foto atau coba lagi."
                } else {
                    detectedItems.addAll(results)
                }
            } catch (e: Exception) {
                scanErrorMessage = "Terjadi kegagalan koneksi: ${e.message}"
            } finally {
                isScanning = false
            }
        }
    }

    // Alternate loading of gorgeous local template food calculations
    fun selectTemplateFood(template: FoodTemplate) {
        selectedFoodTemplate = template
        selectedPhotoUri = null
        isScanning = true
        scanErrorMessage = null
        detectedItems.clear()

        viewModelScope.launch {
            try {
                // Simulate quick network check delay
                kotlinx.coroutines.delay(1000)
                val results = GeminiService.getMockScanResult(template.foodName)
                detectedItems.addAll(results)
            } catch (e: Exception) {
                scanErrorMessage = "Gagal memuat template: ${e.message}"
            } finally {
                isScanning = false
            }
        }
    }

    fun addDetectedFoodsToLog(mealType: String, onComplete: () -> Unit) {
        viewModelScope.launch {
            for (item in detectedItems) {
                val newEntry = FoodEntry(
                    entryId = UUID.randomUUID().toString(),
                    foodName = item.foodName,
                    mealType = mealType,
                    portionGram = item.portionGram,
                    calories = item.calories,
                    proteinG = item.proteinG,
                    fatG = item.fatG,
                    carbsG = item.carbsG,
                    photoUri = selectedPhotoUri?.toString() ?: selectedFoodTemplate?.resourceId,
                    loggedAt = System.currentTimeMillis(),
                    source = if (selectedFoodTemplate != null) "search" else "ai_scan"
                )
                repository.insertFoodEntry(newEntry)
            }
            // Clear page state
            clearScanState()
            onComplete()
        }
    }

    fun addManualFood(
        name: String,
        mealType: String,
        grams: Float,
        calories: Float,
        protein: Float,
        fat: Float,
        carbs: Float,
        onComplete: () -> Unit
    ) {
        viewModelScope.launch {
            val manualEntry = FoodEntry(
                entryId = UUID.randomUUID().toString(),
                foodName = name,
                mealType = mealType,
                portionGram = grams,
                calories = calories,
                proteinG = protein,
                fatG = fat,
                carbsG = carbs,
                photoUri = null,
                loggedAt = System.currentTimeMillis(),
                source = "manual"
            )
            repository.insertFoodEntry(manualEntry)
            onComplete()
        }
    }

    fun deleteFoodEntry(entryId: String) {
        viewModelScope.launch {
            repository.deleteFoodEntryById(entryId)
        }
    }

    fun clearScanState() {
        selectedPhotoUri = null
        selectedFoodTemplate = null
        detectedItems.clear()
        scanErrorMessage = null
        isScanning = false
    }
}

// --- Food Templates metadata for interactive offline scanning ---
data class FoodTemplate(
    val foodName: String,
    val description: String,
    val infoLabel: String,
    val resourceId: String // Simple ID key for custom drawing
)

val IndonesianFoodTemplates = listOf(
    FoodTemplate("Nasi Goreng Telur", "Nasi goreng kecap tradisional dengan toping telur ceplok dan acar", "Aroma rempah & manis", "food_nasi_goreng"),
    FoodTemplate("Nasi Padang Rendang", "Nasi padang lengkap dengan bumbu rendang sapi empuk, daun singkong dan sambal ijo", "Kaya rempah gurih", "food_rendang"),
    FoodTemplate("Gado-Gado Betawi", "Sayuran kukus segar disiram saus kentang kacang legendaris", "Gurih manis segar", "food_gado_gado"),
    FoodTemplate("Sate Ayam Madura", "Sate ayam bakar saus kacang komplit (porsi 5 tusuk) dengan lontong", "Manis karamel bakaran", "food_sate"),
    FoodTemplate("Roti Bakar Cokelat Keju", "Roti tawar tebal panggang dilapisi parutan cokelat melimpah dan keju cheddar", "Manis keju gurih", "food_roti_bakar")
)

// --- Root App Container ---
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun CalTrackApp() {
    val navController = rememberNavController()
    val viewModel: CalTrackViewModel = viewModel()
    val profile by viewModel.profileState.collectAsState()

    // Redirect to onboarding if not onboarded yet
    LaunchedEffect(profile) {
        if (!profile.onboarded) {
            navController.navigate(CalTrackRoutes.ONBOARDING) {
                popUpTo(0)
            }
        } else if (navController.currentDestination?.route == CalTrackRoutes.ONBOARDING) {
            navController.navigate(CalTrackRoutes.DASHBOARD) {
                popUpTo(0)
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = CalTrackColors.DeepSlate
    ) {
        NavHost(
            navController = navController,
            startDestination = if (profile.onboarded) CalTrackRoutes.DASHBOARD else CalTrackRoutes.ONBOARDING
        ) {
            composable(CalTrackRoutes.ONBOARDING) {
                OnboardingScreen(viewModel) {
                    navController.navigate(CalTrackRoutes.DASHBOARD) {
                        popUpTo(CalTrackRoutes.ONBOARDING) { inclusive = true }
                    }
                }
            }
            composable(CalTrackRoutes.DASHBOARD) {
                DashboardScreen(navController, viewModel)
            }
            composable(CalTrackRoutes.SCAN) {
                ScanScreen(navController, viewModel)
            }
            composable(CalTrackRoutes.LOG) {
                FoodLogScreen(navController, viewModel)
            }
            composable(CalTrackRoutes.REPORT) {
                ReportScreen(navController, viewModel)
            }
            composable(CalTrackRoutes.PROFILE) {
                ProfileScreen(navController, viewModel)
            }
            composable(CalTrackRoutes.SEARCH) {
                SearchScreen(navController, viewModel)
            }
        }
    }
}

// --- Screen 1: Onboarding & TDEE Wizard ---
@Composable
fun OnboardingScreen(viewModel: CalTrackViewModel, onCompleted: () -> Unit) {
    var step by remember { mutableStateOf(1) }
    var weightString by remember { mutableStateOf("70") }
    var heightString by remember { mutableStateOf("170") }
    var ageString by remember { mutableStateOf("25") }
    var gender by remember { mutableStateOf("Laki-laki") }
    var activityLevel by remember { mutableStateOf("Cukup Aktif") }
    var goal by remember { mutableStateOf("Maintain Weight (Healthy)") }

    Scaffold(
        containerColor = CalTrackColors.DeepSlate
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Header Logo
            Spacer(modifier = Modifier.height(16.dp))
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = "CalTrack Logo",
                tint = CalTrackColors.AccentGreen,
                modifier = Modifier
                    .size(64.dp)
                    .background(CalTrackColors.CardSlate, CircleShape)
                    .padding(12.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "CalTrack AI",
                color = CalTrackColors.TextWhite,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Text(
                text = "Hitung TDEE & Pola Makan Otomatis",
                color = CalTrackColors.TextMuted,
                fontSize = 14.sp
            )

            Spacer(modifier = Modifier.height(32.dp))

            // Step Progress Cards
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Langkah $step dari 3",
                        color = CalTrackColors.AccentGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    AnimatedContent(targetState = step, label = "stepAnimation") { currentStep ->
                        when (currentStep) {
                            1 -> StepOne(
                                weight = weightString,
                                onWeightChanged = { weightString = it },
                                height = heightString,
                                onHeightChanged = { heightString = it },
                                age = ageString,
                                onAgeChanged = { ageString = it },
                                gender = gender,
                                onGenderChanged = { gender = it }
                            )
                            2 -> StepTwo(
                                selectedActivity = activityLevel,
                                onSelectedChanged = { activityLevel = it }
                            )
                            3 -> StepThree(
                                selectedGoal = goal,
                                onSelectedChanged = { goal = it }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (step > 1) {
                            OutlinedButton(
                                onClick = { step-- },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CalTrackColors.TextWhite),
                                border = BorderStroke(1.dp, CalTrackColors.TextMuted)
                            ) {
                                Text("Kembali")
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        Button(
                            onClick = {
                                if (step < 3) {
                                    step++
                                } else {
                                    val w = weightString.toFloatOrNull() ?: 70f
                                    val h = heightString.toFloatOrNull() ?: 170f
                                    val a = ageString.toIntOrNull() ?: 25
                                    viewModel.saveProfile(w, h, a, gender, activityLevel, goal, onCompleted)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                            modifier = Modifier.testTag("onboarding_next_button")
                        ) {
                            Text(if (step < 3) "Lanjutkan" else "Mulai CalTrack AI", color = CalTrackColors.DeepSlate, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StepOne(
    weight: String, onWeightChanged: (String) -> Unit,
    height: String, onHeightChanged: (String) -> Unit,
    age: String, onAgeChanged: (String) -> Unit,
    gender: String, onGenderChanged: (String) -> Unit
) {
    Column {
        Text("Data Fisik Anda", color = CalTrackColors.TextWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("Digunakan untuk menghitung pengeluaran energi harian (BMR)", color = CalTrackColors.TextMuted, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(16.dp))

        // Gender toggles
        Text("Biologi Seks", color = CalTrackColors.TextWhite, fontSize = 14.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("Laki-laki", "Perempuan").forEach { g ->
                val active = gender == g
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                        .border(
                            1.dp,
                            if (active) CalTrackColors.AccentGreen else CalTrackColors.TextMuted,
                            RoundedCornerShape(8.dp)
                        )
                        .background(
                            if (active) CalTrackColors.AccentGreen.copy(0.15f) else Color.Transparent,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { onGenderChanged(g) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(g, color = if (active) CalTrackColors.AccentGreen else CalTrackColors.TextWhite, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Inputs
        OutlinedTextField(
            value = weight,
            onValueChange = onWeightChanged,
            label = { Text("Berat Badan (kg)") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = CalTrackColors.TextWhite,
                unfocusedTextColor = CalTrackColors.TextWhite,
                focusedBorderColor = CalTrackColors.AccentGreen,
                unfocusedBorderColor = CalTrackColors.TextMuted,
                focusedLabelColor = CalTrackColors.AccentGreen,
                unfocusedLabelColor = CalTrackColors.TextMuted
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = height,
                onValueChange = onHeightChanged,
                label = { Text("Tinggi (cm)") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = CalTrackColors.TextWhite,
                    unfocusedTextColor = CalTrackColors.TextWhite,
                    focusedBorderColor = CalTrackColors.AccentGreen,
                    unfocusedBorderColor = CalTrackColors.TextMuted,
                    focusedLabelColor = CalTrackColors.AccentGreen,
                    unfocusedLabelColor = CalTrackColors.TextMuted
                ),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp)
            )

            OutlinedTextField(
                value = age,
                onValueChange = onAgeChanged,
                label = { Text("Usia (tahun)") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = CalTrackColors.TextWhite,
                    unfocusedTextColor = CalTrackColors.TextWhite,
                    focusedBorderColor = CalTrackColors.AccentGreen,
                    unfocusedBorderColor = CalTrackColors.TextMuted,
                    focusedLabelColor = CalTrackColors.AccentGreen,
                    unfocusedLabelColor = CalTrackColors.TextMuted
                ),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 6.dp)
            )
        }
    }
}

@Composable
fun StepTwo(selectedActivity: String, onSelectedChanged: (String) -> Unit) {
    val activities = listOf(
        "Sangat Jarang (Sedentary)" to "Hampir tidak pernah berolahraga, kerja kantoran",
        "Sering Duduk" to "Olahraga ringan 1-2 kali seminggu",
        "Cukup Aktif" to "Olahraga intensif 3-5 kali seminggu",
        "Sangat Aktif" to "Olahraga berat/atletik setiap hari"
    )

    Column {
        Text("Tingkat Aktivitas", color = CalTrackColors.TextWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("Aktivitas Anda membantu mengestimasi konsumsi kalori basal harian Anda", color = CalTrackColors.TextMuted, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(16.dp))

        activities.forEach { (level, desc) ->
            val isChosen = selectedActivity == level
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .border(
                        1.dp,
                        if (isChosen) CalTrackColors.AccentGreen else CalTrackColors.TextMuted.copy(0.4f),
                        RoundedCornerShape(10.dp)
                    )
                    .background(
                        if (isChosen) CalTrackColors.AccentGreen.copy(0.12f) else Color.Transparent,
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { onSelectedChanged(level) }
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = isChosen,
                        onClick = { onSelectedChanged(level) },
                        colors = RadioButtonDefaults.colors(selectedColor = CalTrackColors.AccentGreen)
                    )
                    Column {
                        Text(level, color = CalTrackColors.TextWhite, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(desc, color = CalTrackColors.TextMuted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun StepThree(selectedGoal: String, onSelectedChanged: (String) -> Unit) {
    val goals = listOf(
        "Shed Weight (Cutting)" to "Mengurangi asupan kalori secara bertahap untuk membakar lemak tubuh",
        "Maintain Weight (Healthy)" to "Menstabilkan berat badan saat ini sambil memperbaiki kualitas metabolisme",
        "Put on Muscle (Bulking)" to "Surplus kalori moderat serta asupan protein tinggi untuk pertumbuhan massa otot"
    )

    Column {
        Text("Tentukan Goal Nutrisi", color = CalTrackColors.TextWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("Kami akan menyusun target asupan makronutrien sesuai goal Anda", color = CalTrackColors.TextMuted, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(16.dp))

        goals.forEach { (goal, desc) ->
            val isChosen = selectedGoal == goal
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .border(
                        1.dp,
                        if (isChosen) CalTrackColors.AccentGreen else CalTrackColors.TextMuted.copy(0.4f),
                        RoundedCornerShape(10.dp)
                    )
                    .background(
                        if (isChosen) CalTrackColors.AccentGreen.copy(0.12f) else Color.Transparent,
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { onSelectedChanged(goal) }
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = isChosen,
                        onClick = { onSelectedChanged(goal) },
                        colors = RadioButtonDefaults.colors(selectedColor = CalTrackColors.AccentGreen)
                    )
                    Column {
                        Text(goal, color = CalTrackColors.TextWhite, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(desc, color = CalTrackColors.TextMuted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

// --- Navigation Bottom Bar ---
@Composable
fun CalTrackBottomBar(navController: NavHostController, currentRoute: String) {
    NavigationBar(
        containerColor = CalTrackColors.CardSlate,
        tonalElevation = 8.dp
    ) {
        val items = listOf(
            Triple(CalTrackRoutes.DASHBOARD, Icons.Default.Dashboard, "Dahsboard"),
            Triple(CalTrackRoutes.LOG, Icons.Default.Assignment, "Food Log"),
            Triple(CalTrackRoutes.REPORT, Icons.Default.BarChart, "Laporan"),
            Triple(CalTrackRoutes.PROFILE, Icons.Default.Person, "Profil")
        )

        items.forEach { (route, icon, label) ->
            val selected = currentRoute == route
            NavigationBarItem(
                selected = selected,
                onClick = {
                    if (currentRoute != route) {
                        navController.navigate(route) {
                            popUpTo(CalTrackRoutes.DASHBOARD) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                },
                icon = { Icon(icon, contentDescription = label) },
                label = { Text(label, fontSize = 11.sp) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = CalTrackColors.AccentGreen,
                    unselectedIconColor = CalTrackColors.TextMuted,
                    selectedTextColor = CalTrackColors.AccentGreen,
                    unselectedTextColor = CalTrackColors.TextMuted,
                    indicatorColor = CalTrackColors.LightGreen
                )
            )
        }
    }
}

// --- Screen 2: Dashboard (Home) ---
@Composable
fun DashboardScreen(navController: NavHostController, viewModel: CalTrackViewModel) {
    val profile by viewModel.profileState.collectAsState()
    val todayEntries by viewModel.todayEntriesState.collectAsState()

    var showStepsEditDialog by remember { mutableStateOf(false) }
    var stepsInputVal by remember { mutableStateOf(viewModel.todaySteps.toString()) }
    var targetInputVal by remember { mutableStateOf(viewModel.stepTarget.toString()) }

    var showExerciseDialog by remember { mutableStateOf(false) }
    var selectedExerciseType by remember { mutableStateOf("Jogging / Lari") }
    var exerciseDurationInput by remember { mutableStateOf("30") }

    // Aggregate today's macros
    val totalCalories = todayEntries.sumOf { it.calories.toDouble() }.toFloat()
    val totalProtein = todayEntries.sumOf { it.proteinG.toDouble() }.toFloat()
    val totalFat = todayEntries.sumOf { it.fatG.toDouble() }.toFloat()
    val totalCarbs = todayEntries.sumOf { it.carbsG.toDouble() }.toFloat()

    val calorieRemaining = maxOf(0f, profile.calorieTarget - totalCalories)

    Scaffold(
        containerColor = CalTrackColors.DeepSlate,
        bottomBar = { CalTrackBottomBar(navController, CalTrackRoutes.DASHBOARD) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    viewModel.clearScanState()
                    navController.navigate(CalTrackRoutes.SCAN)
                },
                containerColor = CalTrackColors.CalorieGold,
                contentColor = Color.White,
                modifier = Modifier
                    .size(64.dp)
                    .testTag("scan_fab")
            ) {
                Icon(Icons.Filled.CameraAlt, contentDescription = "Scan Makanan", modifier = Modifier.size(28.dp))
            }
        },
        floatingActionButtonPosition = FabPosition.Center
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(18.dp))

            // Greeting Row with User Profile Icon (Monogram AJ / initials)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { navController.navigate(CalTrackRoutes.PROFILE) }
                ) {
                    // Profile Monogram Avatar (Alex Jhon style)
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(CalTrackColors.LightGreen, CircleShape)
                            .border(1.5.dp, CalTrackColors.AccentGreen, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "AJ",
                            color = CalTrackColors.AccentGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = "Selamat pagi,",
                            fontSize = 11.sp,
                            color = CalTrackColors.TextMuted
                        )
                        Text(
                            text = "Alex Jhon 👋",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = CalTrackColors.TextWhite
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { navController.navigate(CalTrackRoutes.SEARCH) },
                        modifier = Modifier
                            .size(38.dp)
                            .background(CalTrackColors.CardSlate, CircleShape)
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Manual Search", tint = CalTrackColors.TextWhite, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = { /* Simulated Notifications */ },
                        modifier = Modifier
                            .size(38.dp)
                            .background(CalTrackColors.CardSlate, CircleShape)
                    ) {
                        Icon(Icons.Default.Notifications, contentDescription = "Notifications", tint = CalTrackColors.TextMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Giant Premium Calorie Goal Card with beautiful Orange-Coral Gradient
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFFFA5D3B),
                                    Color(0xFFFF7A59)
                                )
                            )
                        )
                        .padding(18.dp)
                ) {
                    // 1. Weekly Calendar Row (Su Mo Tu Today Th Fr Sa)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val days = listOf("Su", "Mo", "Tu", "Today", "Th", "Fr", "Sa")
                        days.forEach { dayName ->
                            val isToday = dayName == "Today"
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isToday) Color.White.copy(0.25f) else Color.Transparent)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = dayName,
                                    fontSize = 10.sp,
                                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isToday) Color.White else Color.White.copy(0.7f)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // 2. Custom Semicircular White Gauge Arc
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        Box(
                            modifier = Modifier.size(130.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val progressFraction = if (profile.calorieTarget > 0) totalCalories / profile.calorieTarget else 0f
                            val progressSweet = animateFloatAsState(targetValue = minOf(1.0f, progressFraction), label = "circleAnim").value

                            Canvas(modifier = Modifier.size(116.dp)) {
                                // Semicircle track (from 140 to 380 degrees)
                                drawArc(
                                    color = Color.White.copy(0.20f),
                                    startAngle = 140f,
                                    sweepAngle = 260f,
                                    useCenter = false,
                                    style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                                )
                                // Active arc representation
                                drawArc(
                                    color = Color.White,
                                    startAngle = 140f,
                                    sweepAngle = progressSweet * 260f,
                                    useCenter = false,
                                    style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }

                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "${Math.round(calorieRemaining)}",
                                    color = Color.White,
                                    fontSize = 32.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "kkal tersisa",
                                    color = Color.White.copy(0.8f),
                                    fontSize = 11.sp
                                )
                            }
                        }

                        // Target labels side-column in Coral background
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                "Makan Hari Ini",
                                color = Color.White.copy(0.8f),
                                fontSize = 11.sp
                            )
                            Text(
                                "${totalCalories.toInt()} Kkal",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                "Target Kalori",
                                color = Color.White.copy(0.8f),
                                fontSize = 11.sp
                            )
                            Text(
                                "${profile.calorieTarget.toInt()} Kkal",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // 3. Mini capsules inside the orange card
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(0.12f))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Filled.Restaurant, contentDescription = "Food intake", tint = Color.White, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Asupan: ${totalCalories.toInt()} kkal", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(0.12f))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Filled.DirectionsRun, contentDescription = "Exercise burned", tint = Color.White, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Latihan: ${viewModel.todayExerciseCalories} kkal", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // "Start your next habit" Promo Card to initiate the scan flow immediately
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { navController.navigate(CalTrackRoutes.SCAN) },
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(Color(0xFFFFF7ED), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "App core feature", tint = Color(0xFFFA5D3B), modifier = Modifier.size(20.dp))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Mulai Kebiasaan Baru Anda", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Analisis nutrisi otomatis via foto", color = CalTrackColors.TextMuted, fontSize = 11.sp)
                        }
                    }

                    Button(
                        onClick = { navController.navigate(CalTrackRoutes.SCAN) },
                        colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text("Mulai", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Two Columns: Track Step counts (Left) vs Practice workout sessions (Right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Steps Card (Left) - Interactive! Click opens dialog to edit steps & target
                Card(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            stepsInputVal = viewModel.todaySteps.toString()
                            targetInputVal = viewModel.stepTarget.toString()
                            showStepsEditDialog = true
                        },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.DirectionsWalk, contentDescription = "Steps icon", tint = Color(0xFFF97316), modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Langkah", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Edit Target Langkah",
                                tint = Color(0xFFF97316),
                                modifier = Modifier.size(14.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Target: ${viewModel.stepTarget}", color = CalTrackColors.TextMuted, fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(2.dp))

                        // Interactive steps count label
                        Text("${viewModel.todaySteps}", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 20.sp)

                        Spacer(modifier = Modifier.height(8.dp))

                        val stepFraction = if (viewModel.stepTarget > 0) minOf(1.0f, viewModel.todaySteps.toFloat() / viewModel.stepTarget.toFloat()) else 1.0f
                        LinearProgressIndicator(
                            progress = { stepFraction },
                            color = Color(0xFFF97316),
                            trackColor = Color(0xFFFFEDD5),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )

                        Spacer(modifier = Modifier.height(4.dp))
                        Text("${Math.round(stepFraction * 100)}% selesai", color = CalTrackColors.TextMuted, fontSize = 9.sp)
                    }
                }

                // Exercise Card (Right) - Interactive! Click "+ Latihan" opens exercises dialog
                Card(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.FitnessCenter, contentDescription = "Exercise icon", tint = Color(0xFF0EA5E9), modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Latihan", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
 
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Kalori", color = CalTrackColors.TextMuted, fontSize = 10.sp)
                                Text("${viewModel.todayExerciseCalories} kkal", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Column {
                                Text("Durasi", color = CalTrackColors.TextMuted, fontSize = 10.sp)
                                Text("${viewModel.todayExerciseDurationMin} mnt", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
 
                        Spacer(modifier = Modifier.height(10.dp))
 
                        // Interactively add exercise via dialog selection
                        OutlinedButton(
                            onClick = {
                                showExerciseDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp),
                            contentPadding = PaddingValues(0.dp),
                            border = BorderStroke(1.dp, CalTrackColors.AccentGreen.copy(0.5f)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("+ Latihan", color = CalTrackColors.AccentGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Macro Nutrients Breakdown Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Breakdown Nutrisi Makro", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(12.dp))

                    MacroLinearBar(
                        label = "Protein (Otot & Sel)",
                        color = CalTrackColors.ProteinCyan,
                        current = totalProtein,
                        target = profile.proteinTarget,
                        tag = "P"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    MacroLinearBar(
                        label = "Lemak (Hormon & Cadangan)",
                        color = CalTrackColors.FatOrange,
                        current = totalFat,
                        target = profile.fatTarget,
                        tag = "F"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    MacroLinearBar(
                        label = "Karbohidrat (Energi Utama)",
                        color = CalTrackColors.CarbsPink,
                        current = totalCarbs,
                        target = profile.carbsTarget,
                        tag = "C"
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Water Tracker block (styled like standard screen hydration cards)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.LocalDrink,
                            contentDescription = "Water Tracker",
                            tint = Color(0xFF3F9EF0),
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Asupan Hidrasi", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Saran: 8 gelas (per hari)", color = CalTrackColors.TextMuted, fontSize = 11.sp)
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (viewModel.todayWaterCups > 0) viewModel.todayWaterCups-- },
                            modifier = Modifier
                                .background(CalTrackColors.DeepSlate, CircleShape)
                                .size(34.dp)
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "Kurang air", tint = CalTrackColors.TextWhite, modifier = Modifier.size(16.dp))
                        }

                        Text(
                            "${viewModel.todayWaterCups} Gelas",
                            color = CalTrackColors.TextWhite,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp),
                            fontSize = 14.sp
                        )

                        IconButton(
                            onClick = { viewModel.todayWaterCups++ },
                            modifier = Modifier
                                .background(CalTrackColors.LightGreen, CircleShape)
                                .size(34.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Tambah air", tint = CalTrackColors.AccentGreen, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Today's Food Logs list
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Daftar Makan Hari Ini", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                TextButton(onClick = { navController.navigate(CalTrackRoutes.LOG) }) {
                    Text("Semua Log", color = CalTrackColors.AccentGreen, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }

            if (todayEntries.isEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = CalTrackColors.CardSlate,
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Outlined.RestaurantMenu, contentDescription = "Empty Log", tint = CalTrackColors.TextMuted, modifier = Modifier.size(36.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Belum ada log makanan hari ini", color = CalTrackColors.TextMuted, fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Tekan kamera di bawah untuk deteksi nutrisi otomatis!", color = CalTrackColors.AccentGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                }
            } else {
                todayEntries.take(4).forEach { food ->
                    FoodListItem(entry = food, onDelete = { viewModel.deleteFoodEntry(food.entryId) })
                }
            }

            Spacer(modifier = Modifier.height(85.dp)) // Avoid blocking FAB
        }
    }

    if (showStepsEditDialog) {
        Dialog(onDismissRequest = { showStepsEditDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Edit Target & Langkah 🏃",
                        color = CalTrackColors.TextWhite,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    
                    OutlinedTextField(
                        value = stepsInputVal,
                        onValueChange = { stepsInputVal = it },
                        label = { Text("Langkah Hari Ini", color = CalTrackColors.TextMuted) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = CalTrackColors.TextWhite,
                            unfocusedTextColor = CalTrackColors.TextWhite,
                            focusedBorderColor = CalTrackColors.AccentGreen,
                            unfocusedBorderColor = Color(0xFFE2E8F0)
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Spacer(modifier = Modifier.height(10.dp))
                    
                    OutlinedTextField(
                        value = targetInputVal,
                        onValueChange = { targetInputVal = it },
                        label = { Text("Target Langkah Harian", color = CalTrackColors.TextMuted) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = CalTrackColors.TextWhite,
                            unfocusedTextColor = CalTrackColors.TextWhite,
                            focusedBorderColor = CalTrackColors.AccentGreen,
                            unfocusedBorderColor = Color(0xFFE2E8F0)
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Spacer(modifier = Modifier.height(20.dp))
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { showStepsEditDialog = false }) {
                            Text("Batal", color = CalTrackColors.TextMuted, fontSize = 14.sp)
                        }
                        
                        Button(
                            onClick = {
                                stepsInputVal.toIntOrNull()?.let { viewModel.todaySteps = it }
                                targetInputVal.toIntOrNull()?.let { viewModel.stepTarget = it }
                                showStepsEditDialog = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Simpan", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }

    if (showExerciseDialog) {
        Dialog(onDismissRequest = { showExerciseDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Catat Latihan Baru 🏋️",
                        color = CalTrackColors.TextWhite,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    
                    Text(
                        "Pilih jenis olahraga & durasinya:",
                        color = CalTrackColors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    
                    val exerciseMetRates = listOf(
                        "Jogging / Lari" to 10,
                        "Bersepeda" to 7,
                        "Jalan Santai" to 4,
                        "Berenang" to 8,
                        "Gym & Angkat Beban" to 5,
                        "Yoga / Peregangan" to 3
                    )
                    
                    // Simple selection list
                    exerciseMetRates.forEach { (type, rate) ->
                        val isSelected = selectedExerciseType == type
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) CalTrackColors.LightGreen else CalTrackColors.DeepSlate)
                                .border(1.dp, if (isSelected) CalTrackColors.AccentGreen else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable { selectedExerciseType = type }
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = type,
                                    color = CalTrackColors.TextWhite,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = "~$rate kkal/mnt",
                                    color = CalTrackColors.TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(14.dp))
                    
                    OutlinedTextField(
                        value = exerciseDurationInput,
                        onValueChange = { exerciseDurationInput = it },
                        label = { Text("Durasi Olahraga (Menit)", color = CalTrackColors.TextMuted) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = CalTrackColors.TextWhite,
                            unfocusedTextColor = CalTrackColors.TextWhite,
                            focusedBorderColor = CalTrackColors.AccentGreen,
                            unfocusedBorderColor = Color(0xFFE2E8F0)
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Spacer(modifier = Modifier.height(10.dp))
                    
                    // Live dynamic burned calories estimation
                    val minutesInt = exerciseDurationInput.toIntOrNull() ?: 0
                    val rateMap = exerciseMetRates.toMap()
                    val selectedRate = rateMap[selectedExerciseType] ?: 5
                    val estimatedBurned = minutesInt * selectedRate
                    
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFFEF3C7))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = "Estimasi Pembakaran: $estimatedBurned kkal",
                            color = Color(0xFFB45309),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(18.dp))
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { showExerciseDialog = false }) {
                            Text("Batal", color = CalTrackColors.TextMuted, fontSize = 14.sp)
                        }
                        
                        Button(
                            onClick = {
                                if (minutesInt > 0) {
                                    viewModel.todayExerciseCalories += estimatedBurned
                                    viewModel.todayExerciseDurationMin += minutesInt
                                }
                                showExerciseDialog = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Simpan Latihan", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StatLabel(title: String, value: String, color: Color) {
    Column {
        Text(title, color = CalTrackColors.TextMuted, fontSize = 11.sp)
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
fun MacroLinearBar(label: String, color: Color, current: Float, target: Float, tag: String) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .background(color, RoundedCornerShape(4.dp))
                        .padding(2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(tag, color = CalTrackColors.DeepSlate, fontWeight = FontWeight.Bold, fontSize = 9.sp)
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(label, color = CalTrackColors.TextWhite, fontSize = 12.sp)
            }
            Text(
                "${Math.round(current)}g / ${Math.round(target)}g",
                color = CalTrackColors.TextWhite,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        LinearProgressIndicator(
            progress = { if (target > 0) minOf(1.0f, current / target) else 0f },
            color = color,
            trackColor = CalTrackColors.AccentGreen.copy(0.10f),
            strokeCap = StrokeCap.Round,
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
        )
    }
}

// --- Screen 3: Scan / Camera (Viewfinder, File picker, Templates) ---
@Composable
fun ScanScreen(navController: NavHostController, viewModel: CalTrackViewModel) {
    val context = LocalContext.current
    val systemTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    // Launchers for Gallery selection & simulated photo uploads
    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.selectedPhotoUri = uri
            viewModel.selectedFoodTemplate = null
            // Convert to bitmap & run AI vision
            try {
                val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
                val bitmap = BitmapFactory.decodeStream(inputStream)
                if (bitmap != null) {
                    viewModel.analyzeImage(bitmap)
                } else {
                    viewModel.scanErrorMessage = "Format gambar tidak didukung."
                }
            } catch (e: Exception) {
                viewModel.scanErrorMessage = "Gagal memproses gambar: ${e.message}"
            }
        }
    }

    var showExplanationDialog by remember { mutableStateOf(false) }
    var selectedMealType by remember { mutableStateOf("lunch") }

    Scaffold(
        containerColor = CalTrackColors.DeepSlate,
        topBar = {
            TopAppBar(
                title = { Text("AI Food Scanner via Foto", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali", tint = CalTrackColors.TextWhite)
                    }
                },
                actions = {
                    IconButton(onClick = { showExplanationDialog = true }) {
                        Icon(Icons.Default.HelpOutline, contentDescription = "Cara Beroperasi", tint = CalTrackColors.AccentGreen)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CalTrackColors.DeepSlate)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Camera/Viewfinder simulated panel or analyzed display
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(CalTrackColors.CardSlate)
                    .border(2.dp, CalTrackColors.AccentGreen, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                // If a photo gets picked
                if (viewModel.selectedPhotoUri != null) {
                    AsyncImage(
                        model = viewModel.selectedPhotoUri,
                        contentDescription = "Captured Food",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else if (viewModel.selectedFoodTemplate != null) {
                    // Draw a gorgeous visual placeholder representing food
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        CalTrackColors.CardSlate,
                                        CalTrackColors.DeepSlate
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FoodTypeImage(
                                colorOfFoodType(viewModel.selectedFoodTemplate!!.resourceId),
                                contentDescription = viewModel.selectedFoodTemplate!!.foodName,
                                modifier = Modifier.size(90.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = viewModel.selectedFoodTemplate!!.foodName,
                                color = CalTrackColors.TextWhite,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                            Text(
                                text = viewModel.selectedFoodTemplate!!.infoLabel,
                                color = CalTrackColors.TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    // Empty viewfinder camera guide
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Camera,
                            contentDescription = "Simulated Camera",
                            tint = CalTrackColors.AccentGreen.copy(0.8f),
                            modifier = Modifier.size(54.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Arahkan kamera ke piring makanan Anda",
                            color = CalTrackColors.TextWhite,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Tekan Pilih Foto Galeri atau pilih Template Makanan Lokal di bawah",
                            color = CalTrackColors.TextMuted,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                // Top camera overlays
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(0.4f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("AI Vision Live", color = CalTrackColors.AccentGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }

                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(0.4f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(systemTime, color = Color.White, fontSize = 10.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Action Selection Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Button(
                    onClick = { galleryLauncher.launch("image/*") },
                    colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .testTag("gallery_button")
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = "Galeri", tint = CalTrackColors.DeepSlate)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pilih Foto Galeri", color = CalTrackColors.DeepSlate, fontWeight = FontWeight.Bold)
                }

                if (viewModel.selectedPhotoUri != null || viewModel.selectedFoodTemplate != null) {
                    OutlinedButton(
                        onClick = { viewModel.clearScanState() },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CalTrackColors.TextWhite),
                        border = BorderStroke(1.dp, CalTrackColors.TextMuted),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Batalkan")
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // If empty, suggest standard templates (For instant demo in emulator!)
            if (viewModel.selectedPhotoUri == null && viewModel.selectedFoodTemplate == null) {
                Text(
                    text = "Template Makanan Indonesia Terverifikasi (Rekomendasi Simulator!)",
                    color = CalTrackColors.TextWhite,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
                Spacer(modifier = Modifier.height(10.dp))

                IndonesianFoodTemplates.forEach { template ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable { viewModel.selectTemplateFood(template) },
                        colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(CalTrackColors.DeepSlate, RoundedCornerShape(8.dp))
                                    .padding(6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                FoodTypeImage(
                                    colorOfFoodType(template.resourceId),
                                    contentDescription = template.foodName,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(template.foodName, color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(template.description, color = CalTrackColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Pilih", tint = CalTrackColors.AccentGreen)
                        }
                    }
                }
            }

            // Results overlay/porsi block if items loaded
            if (viewModel.isScanning) {
                Spacer(modifier = Modifier.height(30.dp))
                CircularProgressIndicator(color = CalTrackColors.AccentGreen)
                Spacer(modifier = Modifier.height(10.dp))
                Text("AI sedang menganalisis berat porsi & kandungan nutrisi...", color = CalTrackColors.TextWhite, fontSize = 13.sp)
            } else if (viewModel.scanErrorMessage != null) {
                Spacer(modifier = Modifier.height(20.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFEF4444).copy(0.15f)),
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, Color(0xFFEF4444))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Analis Gagal", color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)
                        Text(viewModel.scanErrorMessage!!, color = Color(0xFFEF4444), fontSize = 12.sp)
                    }
                }
            } else if (viewModel.detectedItems.isNotEmpty()) {
                Spacer(modifier = Modifier.height(20.dp))
                // Meal Type Picker
                Text("Pilih Sesi Makan Log:", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf("breakfast" to "Sarapan", "lunch" to "Siang", "dinner" to "Malam", "snack" to "Cemilan").forEach { (type, label) ->
                        val isSel = selectedMealType == type
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 3.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSel) CalTrackColors.AccentGreen else CalTrackColors.CardSlate)
                                .clickable { selectedMealType = type }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (isSel) Color.White else CalTrackColors.TextWhite, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text("Hasil Estimasi Nutrisi AI Vision", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.fillMaxWidth())

                // List of detected components
                var portionScaleFactor by remember { mutableStateOf(1.0f) }
                var editingItem by remember { mutableStateOf<ScaledFoodItem?>(null) }
                var editingIndex by remember { mutableStateOf(-1) }

                // Map elements dynamically based on portion slider
                val scaledItems = viewModel.detectedItems.map { it.scaleBy(portionScaleFactor) }

                scaledItems.forEachIndexed { index, item ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Default.Adjust,
                                        contentDescription = "Food part",
                                        tint = if (item.confidence > 0.8f) CalTrackColors.AccentGreen else CalTrackColors.CalorieGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(item.foodName, color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    
                                    // ✏️ Edit Action Button
                                    IconButton(
                                        onClick = {
                                            editingItem = item
                                            editingIndex = index
                                        },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "Ubah data secara manual",
                                            tint = CalTrackColors.AccentGreen,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }

                                Text(
                                    "${Math.round(item.portionGram)} Gram",
                                    color = CalTrackColors.AccentGreen,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }

                            // Macros Row inside item card
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatGridItem("Kkal", "${Math.round(item.calories)}", CalTrackColors.CalorieGold)
                                StatGridItem("Pro", "${item.proteinG}g", CalTrackColors.ProteinCyan)
                                StatGridItem("Lemak", "${item.fatG}g", CalTrackColors.FatOrange)
                                StatGridItem("Karbo", "${item.carbsG}g", CalTrackColors.CarbsPink)
                            }

                            // Low Confidence Alert if applicable
                            if (item.confidence < 0.80f) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            CalTrackColors.CalorieGold.copy(0.12f),
                                            RoundedCornerShape(6.dp)
                                        )
                                        .padding(6.dp)
                                ) {
                                    Icon(Icons.Filled.Warning, contentDescription = "Confidence limits", tint = CalTrackColors.CalorieGold, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        "Akurasi AI rendah (${Math.round(item.confidence * 100)}%). Geser slider porsi atau edit manual.",
                                        color = CalTrackColors.CalorieGold,
                                        fontSize = 9.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // Interactive Dialog for manual editing
                if (editingItem != null) {
                    var editFoodName by remember(editingItem) { mutableStateOf(editingItem!!.foodName) }
                    var editPortion by remember(editingItem) { mutableStateOf(editingItem!!.portionGram.toInt().toString()) }
                    var editCalories by remember(editingItem) { mutableStateOf(editingItem!!.calories.toInt().toString()) }
                    var editProtein by remember(editingItem) { mutableStateOf(editingItem!!.proteinG.toString()) }
                    var editFat by remember(editingItem) { mutableStateOf(editingItem!!.fatG.toString()) }
                    var editCarbs by remember(editingItem) { mutableStateOf(editingItem!!.carbsG.toString()) }

                    Dialog(onDismissRequest = { editingItem = null }) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, CalTrackColors.AccentGreen.copy(0.5f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(18.dp)
                                    .verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Suaikan Nutrisi Manual ✏️", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Spacer(modifier = Modifier.height(14.dp))

                                OutlinedTextField(
                                    value = editFoodName,
                                    onValueChange = { editFoodName = it },
                                    label = { Text("Nama Makanan", color = CalTrackColors.TextMuted, fontSize = 12.sp) },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = CalTrackColors.TextWhite,
                                        unfocusedTextColor = CalTrackColors.TextWhite,
                                        focusedBorderColor = CalTrackColors.AccentGreen,
                                        unfocusedBorderColor = Color(0xFFE2E8F0)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(10.dp))

                                OutlinedTextField(
                                    value = editPortion,
                                    onValueChange = { editPortion = it },
                                    label = { Text("Porsi (Gram)", color = CalTrackColors.TextMuted, fontSize = 12.sp) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = CalTrackColors.TextWhite,
                                        unfocusedTextColor = CalTrackColors.TextWhite,
                                        focusedBorderColor = CalTrackColors.AccentGreen,
                                        unfocusedBorderColor = Color(0xFFE2E8F0)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(10.dp))

                                OutlinedTextField(
                                    value = editCalories,
                                    onValueChange = { editCalories = it },
                                    label = { Text("Kalori (Kkal)", color = CalTrackColors.TextMuted, fontSize = 12.sp) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = CalTrackColors.TextWhite,
                                        unfocusedTextColor = CalTrackColors.TextWhite,
                                        focusedBorderColor = CalTrackColors.AccentGreen,
                                        unfocusedBorderColor = Color(0xFFE2E8F0)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(10.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = editProtein,
                                        onValueChange = { editProtein = it },
                                        label = { Text("Protein (g)", color = CalTrackColors.TextMuted, fontSize = 10.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = CalTrackColors.TextWhite,
                                            unfocusedTextColor = CalTrackColors.TextWhite,
                                            focusedBorderColor = CalTrackColors.AccentGreen,
                                            unfocusedBorderColor = Color(0xFFE2E8F0)
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )

                                    OutlinedTextField(
                                        value = editFat,
                                        onValueChange = { editFat = it },
                                        label = { Text("Lemak (g)", color = CalTrackColors.TextMuted, fontSize = 10.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = CalTrackColors.TextWhite,
                                            unfocusedTextColor = CalTrackColors.TextWhite,
                                            focusedBorderColor = CalTrackColors.AccentGreen,
                                            unfocusedBorderColor = Color(0xFFE2E8F0)
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )

                                    OutlinedTextField(
                                        value = editCarbs,
                                        onValueChange = { editCarbs = it },
                                        label = { Text("Karbo (g)", color = CalTrackColors.TextMuted, fontSize = 10.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = CalTrackColors.TextWhite,
                                            unfocusedTextColor = CalTrackColors.TextWhite,
                                            focusedBorderColor = CalTrackColors.AccentGreen,
                                            unfocusedBorderColor = Color(0xFFE2E8F0)
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                Spacer(modifier = Modifier.height(18.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    TextButton(onClick = { editingItem = null }) {
                                        Text("Batal", color = CalTrackColors.TextMuted, fontSize = 12.sp)
                                    }

                                    Button(
                                        onClick = {
                                            val updatedPortion = editPortion.toFloatOrNull() ?: editingItem!!.portionGram
                                            val updatedCal = editCalories.toFloatOrNull() ?: editingItem!!.calories
                                            val updatedPro = editProtein.toFloatOrNull() ?: editingItem!!.proteinG
                                            val updatedFat = editFat.toFloatOrNull() ?: editingItem!!.fatG
                                            val updatedCarb = editCarbs.toFloatOrNull() ?: editingItem!!.carbsG

                                            val adjustedItem = ScaledFoodItem(
                                                foodName = editFoodName,
                                                portionGram = updatedPortion,
                                                calories = updatedCal,
                                                proteinG = updatedPro,
                                                fatG = updatedFat,
                                                carbsG = updatedCarb,
                                                confidence = 1.0f
                                            )

                                            if (editingIndex in viewModel.detectedItems.indices) {
                                                // Save manual adjustment back to viewModel.detectedItems
                                                viewModel.detectedItems[editingIndex] = adjustedItem
                                                // Reset portion modifier slider back to 1.0f (100%) so manual edits are precisely logged
                                                portionScaleFactor = 1.0f
                                            }
                                            editingItem = null
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen)
                                    ) {
                                        Text("Simpan", color = CalTrackColors.DeepSlate, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Interactive slider harian portion adjustment (F-01: "Slider porsi memungkinkan penyesuaian dari 50% hingga 300% estimasi AI")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                    border = BorderStroke(1.dp, CalTrackColors.AccentGreen.copy(0.3f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Sesuaikan Ukuran Porsi", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(
                                "${Math.round(portionScaleFactor * 100)}% Porsi",
                                color = CalTrackColors.AccentGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }

                        Slider(
                            value = portionScaleFactor,
                            onValueChange = { portionScaleFactor = it },
                            valueRange = 0.5f..3.0f,
                            steps = 25,
                            colors = SliderDefaults.colors(
                                thumbColor = CalTrackColors.AccentGreen,
                                activeTrackColor = CalTrackColors.AccentGreen,
                                inactiveTrackColor = CalTrackColors.AccentGreen.copy(0.15f)
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Setengah Porsi (50%)", color = CalTrackColors.TextMuted, fontSize = 9.sp)
                            Text("Normal (100%)", color = CalTrackColors.TextMuted, fontSize = 9.sp)
                            Text("Tiga Kali Lipat (300%)", color = CalTrackColors.TextMuted, fontSize = 9.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Save Button
                Button(
                    onClick = {
                        // Apply scaled items globally
                        viewModel.detectedItems.clear()
                        viewModel.detectedItems.addAll(scaledItems)
                        viewModel.addDetectedFoodsToLog(selectedMealType) {
                            navController.navigate(CalTrackRoutes.DASHBOARD) {
                                popUpTo(CalTrackRoutes.DASHBOARD) { inclusive = true }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("confirm_log_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Konfirmasi (\"Tambah ke Log\")", color = CalTrackColors.DeepSlate, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }

            Spacer(modifier = Modifier.height(60.dp))
        }
    }

    // Explanations modal dialog
    if (showExplanationDialog) {
        Dialog(onDismissRequest = { showExplanationDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Petunjuk AI Vision", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "1. Gunakan 'Pilih Foto' untuk memuat gambar piring makan.\n" +
                                "2. AI otomatis menguraikan lauk pauk ganda, mengestimasi berat gram, serta memetakan mikro nutrisinya.\n" +
                                "3. Jika porsi tidak sesuai, gunakan slider porsi harian (50%-300%) sebelum menyimpan ke Log.",
                        color = CalTrackColors.TextWhite,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = { showExplanationDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen)
                    ) {
                        Text("Saya Mengerti", color = CalTrackColors.DeepSlate, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun StatGridItem(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(label, color = CalTrackColors.TextMuted, fontSize = 10.sp)
    }
}

// --- Screen 4: Food Log ---
@Composable
fun FoodLogScreen(navController: NavHostController, viewModel: CalTrackViewModel) {
    val profile by viewModel.profileState.collectAsState()
    val allEntries by viewModel.allEntriesState.collectAsState()

    // Categorization
    val categories = listOf("breakfast" to "Sarapan Pagi", "lunch" to "Makan Siang", "dinner" to "Makan Malam", "snack" to "Cemilan / Snack")

    Scaffold(
        containerColor = CalTrackColors.DeepSlate,
        bottomBar = { CalTrackBottomBar(navController, CalTrackRoutes.LOG) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Semua Histori Log Makanan", color = CalTrackColors.TextWhite, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = { navController.navigate(CalTrackRoutes.SEARCH) }) {
                    Icon(Icons.Filled.Add, contentDescription = "Tambah Manual", tint = CalTrackColors.AccentGreen)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (allEntries.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.Assignment, contentDescription = "Belum ada log", tint = CalTrackColors.TextMuted, modifier = Modifier.size(54.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Belum ada makanan tersimpan", color = CalTrackColors.TextMuted, fontSize = 14.sp)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    categories.forEach { (mealKey, mealTitle) ->
                        val entriesForMeal = allEntries.filter { it.mealType == mealKey }
                        if (entriesForMeal.isNotEmpty()) {
                            item {
                                Text(
                                    text = mealTitle,
                                    color = CalTrackColors.AccentGreen,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    modifier = Modifier.padding(top = 10.dp)
                                )
                            }

                            items(entriesForMeal) { log ->
                                FoodListItem(entry = log, onDelete = { viewModel.deleteFoodEntry(log.entryId) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FoodListItem(entry: FoodEntry, onDelete: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Meal illustration
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(CalTrackColors.DeepSlate, RoundedCornerShape(8.dp))
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                FoodTypeImage(
                    colorOfFoodType(entry.photoUri ?: "food_generic"),
                    contentDescription = entry.foodName,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.foodName,
                    color = CalTrackColors.TextWhite,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${Math.round(entry.portionGram)}g • ${entry.source.uppercase()}",
                    color = CalTrackColors.TextMuted,
                    fontSize = 11.sp
                )
                // Small macros labels
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MacroChipSmall(tag = "P ${entry.proteinG}g", color = CalTrackColors.ProteinCyan)
                    MacroChipSmall(tag = "F ${entry.fatG}g", color = CalTrackColors.FatOrange)
                    MacroChipSmall(tag = "C ${entry.carbsG}g", color = CalTrackColors.CarbsPink)
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${Math.round(entry.calories)} Kkal",
                    color = CalTrackColors.CalorieGold,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete entry", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
fun MacroChipSmall(tag: String, color: Color) {
    Box(
        modifier = Modifier
            .background(color.copy(0.12f), RoundedCornerShape(4.dp))
            .border(0.5.dp, color.copy(0.3f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Text(tag, color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

// --- Screen 5: Laporan & Analytics ---
@Composable
fun ReportScreen(navController: NavHostController, viewModel: CalTrackViewModel) {
    val allEntries by viewModel.allEntriesState.collectAsState()
    val profile by viewModel.profileState.collectAsState()

    // Compute basic statistics over the last 7 days
    val calendar = Calendar.getInstance()
    val dayLabels = mutableListOf<String>()
    val dayCalories = mutableListOf<Float>()

    val sdf = SimpleDateFormat("E", Locale("id", "ID"))

    for (i in 6 downTo 0) {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -i)
        dayLabels.add(sdf.format(cal.time))

        // Get bounds
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val start = cal.timeInMillis
        val end = start + 24 * 60 * 60 * 1000 - 1

        val totalForDay = allEntries.filter { it.loggedAt in start..end }.sumOf { it.calories.toDouble() }.toFloat()
        dayCalories.add(totalForDay)
    }

    Scaffold(
        containerColor = CalTrackColors.DeepSlate,
        bottomBar = { CalTrackBottomBar(navController, CalTrackRoutes.REPORT) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            Text("Laporan & Analitik Nutrisi", color = CalTrackColors.TextWhite, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Evaluasi target energi gizi harian", color = CalTrackColors.TextMuted, fontSize = 12.sp)

            Spacer(modifier = Modifier.height(18.dp))

            // Bar Chart Container draws with plain Compose canvas (F-05: "Grafik tren nutrisi 7/30 hari")
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("Konsumsi Kalori 7 Hari Terakhir", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(24.dp))

                    val maxVal = dayCalories.maxOrNull()?.coerceAtLeast(profile.calorieTarget) ?: profile.calorieTarget

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.SpaceAround,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            dayCalories.forEachIndexed { index, calSum ->
                                val fraction = if (maxVal > 0f) calSum / maxVal else 0.1f
                                val animatedFrac = animateFloatAsState(targetValue = fraction, label = "barAnim").value

                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    // Tooltip calories
                                    if (calSum > 0) {
                                        Text(
                                            "${Math.round(calSum)}",
                                            color = CalTrackColors.CalorieGold,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    // Actual visual bar
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight(0.8f * animatedFrac)
                                            .width(18.dp)
                                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(
                                                        CalTrackColors.AccentGreen,
                                                        CalTrackColors.AccentGreen.copy(0.4f)
                                                    )
                                                )
                                            )
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    // Day initial
                                    Text(
                                        dayLabels[index],
                                        color = CalTrackColors.TextWhite,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        // Target line drawing
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val lineFraction = if (maxVal > 0f) profile.calorieTarget / maxVal else 1f
                            // Since 1f height is at top, we invert: y = height * (1 - fraction)
                            val yOffset = size.height * 0.8f * (1f - lineFraction) + (size.height * 0.2f)

                            drawLine(
                                color = CalTrackColors.AccentGreen.copy(0.35f),
                                start = Offset(0f, yOffset),
                                end = Offset(size.width, yOffset),
                                strokeWidth = 2.dp.toPx()
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.size(10.dp).background(CalTrackColors.AccentGreen.copy(0.35f)))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Garis Target (${Math.round(profile.calorieTarget)} Kkal)", color = CalTrackColors.TextMuted, fontSize = 10.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // AI Weekly Insight Coach Box
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, CalTrackColors.AccentGreen.copy(0.3f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = "AI Coach Idea", tint = CalTrackColors.AccentGreen, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("AI Advisor Insight", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    val averageCalories = dayCalories.filter { it > 0 }.average().toFloat()
                    val insight = if (averageCalories == 0f) {
                        "Belum ada histori nutrisi yang cukup terkumpul. Silakan log makanan sehat Anda agar kami bisa memetakan kualitas harian diet Anda!"
                    } else if (averageCalories < profile.calorieTarget * 0.85f) {
                        "Asupan kalori harian Anda berada di bawah pagu target. Perbanyak asupan protein nabati/hewani Indonesia (seperti tempe atau daging telur) agar metabolisme tetap optimal."
                    } else if (averageCalories > profile.calorieTarget * 1.15f) {
                        "Asupan kalori rata-rata Anda melebihi pagu target harian. Batasi gorengan/minyak berlebih dan optimalkan sayur rebus seperti gado-gado untuk menekan kalori kosong."
                    } else {
                        "Luar biasa! Konsumsi gizi makronutrien dan kalori Anda berhasil dijaga dalam batas seimbang. Pertahankan ritme hidrasi dan pola olah tubuh Anda!"
                    }

                    Text(
                        insight,
                        color = CalTrackColors.TextWhite,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(60.dp))
        }
    }
}

// --- Screen 6: Cari Makanan & Manual Entry ---
@Composable
fun SearchScreen(navController: NavHostController, viewModel: CalTrackViewModel) {
    var searchInput by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") } // All, Meals, Recipes, Foods
    var mealTypeSelection by remember { mutableStateOf("dinner") } // Default to dinner matching the screenshot "Dinner"

    // Dialog state controllers
    var isManualEntryChosen by remember { mutableStateOf(false) }
    var isVoiceLogChosen by remember { mutableStateOf(false) }
    var isBarcodeScanChosen by remember { mutableStateOf(false) }
    var showSuccessToastMessage by remember { mutableStateOf<String?>(null) }

    // Manual Custom Log Dialog fields
    var mName by remember { mutableStateOf("") }
    var mGrams by remember { mutableStateOf("150") }
    var mCals by remember { mutableStateOf("320") }
    var mPro by remember { mutableStateOf("12") }
    var mFat by remember { mutableStateOf("8") }
    var mCarbs by remember { mutableStateOf("45") }

    // Simulated Voice state fields
    var simulatedVoiceInput by remember { mutableStateOf("") }
    var isVoiceProcessing by remember { mutableStateOf(false) }
    var parsedVoiceResult by remember { mutableStateOf<ScaledFoodItem?>(null) }

    // Simulated Barcode state fields
    var selectedScannedBarcodeResult by remember { mutableStateOf<ScaledFoodItem?>(null) }

    // Full comprehensive lists of foods matching historical log values and category choices
    val recentFoodDatabase = listOf(
        // Cat: Foods
        ScaledFoodItem("Daging Sapi Panggang (Meat)", 120f, 256f, 28f, 16f, 0f, 1f), // Foods
        ScaledFoodItem("Pisang Ambon Enak (Banana)", 120f, 114f, 1.5f, 0.3f, 28f, 1f), // Foods
        ScaledFoodItem("Apel Fuji Manis (Apple)", 150f, 104f, 0.4f, 0.2f, 25f, 1f), // Foods
        ScaledFoodItem("Telur Rebus Setengah Matang", 60f, 78f, 6.5f, 5.5f, 0.6f, 1f), // Foods
        ScaledFoodItem("Tempe Orek Manis Gurih", 50f, 110f, 6.5f, 5f, 8f, 1f), // Foods
        // Cat: Meals
        ScaledFoodItem("Nasi Goreng Spesial Telur", 250f, 480f, 12f, 16f, 62f, 1f), // Meals
        ScaledFoodItem("Soto Ayam Lamongan Lengkap", 350f, 320f, 22f, 11f, 26f, 1f), // Meals
        ScaledFoodItem("Paket Bento Sehat Jepang", 300f, 650f, 32f, 20f, 78f, 1f), // Meals
        ScaledFoodItem("Roti Bakar Keju Bandung", 150f, 420f, 10f, 18f, 54f, 1f), // Meals
        // Cat: Recipes
        ScaledFoodItem("Gado-Gado Homemade Ibu Yani", 200f, 320f, 11f, 14f, 35f, 1f), // Recipes
        ScaledFoodItem("Bubur Oats Diet Pisang Madu", 250f, 180f, 6f, 3f, 38f, 1f) // Recipes
    )

    // Helper to map item name to Category
    fun getCategoryOfItem(item: ScaledFoodItem): String {
        return when {
            item.foodName.contains("Daging") || item.foodName.contains("Pisang") || item.foodName.contains("Apel") || item.foodName.contains("Tempe") || item.foodName.contains("Telur") -> "Foods"
            item.foodName.contains("Nasi") || item.foodName.contains("Soto") || item.foodName.contains("Bento") || item.foodName.contains("Roti") -> "Meals"
            else -> "Recipes"
        }
    }

    // Filter elements dynamically combining search and category chips
    val filteredHistoryItems = recentFoodDatabase.filter { item ->
        val matchesSearch = item.foodName.lowercase().contains(searchInput.lowercase())
        val itemCategory = getCategoryOfItem(item)
        val matchesCategory = (selectedCategory == "All") || (selectedCategory == itemCategory)
        matchesSearch && matchesCategory
    }

    Scaffold(
        containerColor = CalTrackColors.DeepSlate,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CalTrackColors.CardSlate)
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { navController.navigateUp() },
                        modifier = Modifier
                            .size(38.dp)
                            .background(CalTrackColors.DeepSlate, CircleShape)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Kembali",
                            tint = CalTrackColors.TextWhite,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Dynamically capitalized meal type title aligned with UI screens
                    Text(
                        text = when (mealTypeSelection) {
                            "breakfast" -> "Sarapan Pagi"
                            "lunch" -> "Makan Siang"
                            "dinner" -> "Makan Malam (Dinner)"
                            else -> "Cemilan / Snack"
                        },
                        color = CalTrackColors.TextWhite,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )

                    // Open custom logging shortcut dialog
                    IconButton(
                        onClick = { isManualEntryChosen = true },
                        modifier = Modifier
                            .size(38.dp)
                            .background(CalTrackColors.LightGreen, CircleShape)
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = "Custom Log",
                            tint = CalTrackColors.AccentGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Mealtypes bottom pill tabs selector (Breakfast/Lunch/Dinner/Snack)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("breakfast" to "Sarapan", "lunch" to "Siang", "dinner" to "Malam", "snack" to "Cemilan").forEach { (type, label) ->
                        val isSel = mealTypeSelection == type
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSel) CalTrackColors.AccentGreen else CalTrackColors.DeepSlate)
                                .clickable { mealTypeSelection = type }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (isSel) Color.White else CalTrackColors.TextMuted,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // "Search for a food" bar with embedded Mic Icon shortcut for Voice Logging
            OutlinedTextField(
                value = searchInput,
                onValueChange = { searchInput = it },
                placeholder = { Text("Search for a food... (e.g. Nasi, Banana)", color = CalTrackColors.TextMuted, fontSize = 13.sp) }, // Matching screenshot exactly "Search for a food"
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search icon", tint = CalTrackColors.TextMuted, modifier = Modifier.size(20.dp)) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (searchInput.isNotEmpty()) {
                            IconButton(onClick = { searchInput = "" }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Clear", tint = CalTrackColors.TextMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = { isVoiceLogChosen = true },
                            modifier = Modifier
                                .size(32.dp)
                                .background(CalTrackColors.LightGreen, CircleShape)
                        ) {
                            Icon(
                                Icons.Filled.Mic,
                                contentDescription = "Voice Log",
                                tint = CalTrackColors.AccentGreen,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manual_search_field"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = CalTrackColors.TextWhite,
                    unfocusedTextColor = CalTrackColors.TextWhite,
                    focusedContainerColor = CalTrackColors.CardSlate,
                    unfocusedContainerColor = CalTrackColors.CardSlate,
                    focusedBorderColor = CalTrackColors.AccentGreen,
                    unfocusedBorderColor = Color(0xFFE2E8F0)
                )
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Category Horizontal Tabs matching the middle phone of Image 1 (All, Meals, Recipes, Foods)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("All", "Meals", "Recipes", "Foods").forEach { category ->
                    val isSelected = selectedCategory == category
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (isSelected) CalTrackColors.AccentGreen else CalTrackColors.CardSlate)
                            .border(1.dp, if (isSelected) Color.Transparent else Color(0xFFE2E8F0), RoundedCornerShape(20.dp))
                            .clickable { selectedCategory = category }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = category,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSelected) Color.White else CalTrackColors.TextMuted
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Side-by-side Logging shortcut cards matching Image 1: Voice Log & Barcode Scan
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Left Card: Voice Log
                Card(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { isVoiceLogChosen = true },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .background(Color(0xFFFAF5FF), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Mic,
                                contentDescription = "Voice log icon",
                                tint = Color(0xFFA855F7), // Elegant Purple matching dynamic visuals
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            "Voice Log",
                            fontWeight = FontWeight.Bold,
                            color = CalTrackColors.TextWhite,
                            fontSize = 13.sp
                        )
                        Text(
                            "Catat makanan instan via suara AI",
                            color = CalTrackColors.TextMuted,
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        )
                    }
                }

                // Right Card: Barcode Scan (Feature 2)
                Card(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { isBarcodeScanChosen = true },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .background(Color(0xFFEEF2FF), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.QrCodeScanner,
                                contentDescription = "Barcode scanner icon",
                                tint = Color(0xFF6366F1), // Royal Indigo color
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            "Barcode Scan",
                            fontWeight = FontWeight.Bold,
                            color = CalTrackColors.TextWhite,
                            fontSize = 13.sp
                        )
                        Text(
                            "Eskplor / Deteksi label nutrisi produk",
                            color = CalTrackColors.TextMuted,
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // History Header matching Image 1: "History" with "Recent" tag
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "History Makanan",
                    color = CalTrackColors.TextWhite,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(CalTrackColors.LightGreen)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.History, contentDescription = "History indicator", tint = CalTrackColors.AccentGreen, modifier = Modifier.size(12.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Recent", color = CalTrackColors.AccentGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // History / Recent list elements
            if (filteredHistoryItems.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Outlined.RestaurantMenu, contentDescription = "Empty filter result", tint = CalTrackColors.TextMuted, modifier = Modifier.size(36.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Tidak menemukan hasil yang cocok", color = CalTrackColors.TextMuted, fontSize = 12.sp)
                    }
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    filteredHistoryItems.forEach { food ->
                        val catTag = getCategoryOfItem(food)
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    // Visual color circle decoration based on Category
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(
                                                when (catTag) {
                                                    "Foods" -> CalTrackColors.ProteinCyan
                                                    "Meals" -> CalTrackColors.FatOrange
                                                    else -> CalTrackColors.CarbsPink
                                                },
                                                CircleShape
                                            )
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))

                                    Column {
                                        Text(
                                            food.foodName,
                                            fontWeight = FontWeight.Bold,
                                            color = CalTrackColors.TextWhite,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            "${Math.round(food.portionGram)}g • ${Math.round(food.calories)} kkal • P: ${food.proteinG}g / K: ${food.carbsG}g",
                                            color = CalTrackColors.TextMuted,
                                            fontSize = 11.sp
                                        )
                                    }
                                }

                                // Quick Plus Action Button to log instantly
                                IconButton(
                                    onClick = {
                                        viewModel.addManualFood(
                                            food.foodName,
                                            mealTypeSelection,
                                            food.portionGram,
                                            food.calories,
                                            food.proteinG,
                                            food.fatG,
                                            food.carbsG
                                        ) {
                                            showSuccessToastMessage = "\"${food.foodName}\" berhasil ditambahkan ke ${mealTypeSelection}!"
                                        }
                                    },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(CalTrackColors.LightGreen, CircleShape)
                                ) {
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = "Tambahkan log harian langsung",
                                        tint = CalTrackColors.AccentGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Action Card button to launch manual custom modal helper
            OutlinedButton(
                onClick = { isManualEntryChosen = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.5.dp, CalTrackColors.AccentGreen)
            ) {
                Icon(Icons.Filled.Build, contentDescription = "Manual setup", tint = CalTrackColors.AccentGreen, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Log Makanan Kustom (Manual)", color = CalTrackColors.AccentGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(40.dp))
        }
    }

    // Interactive Toast/Success Indicator State Dialog
    if (showSuccessToastMessage != null) {
        Dialog(onDismissRequest = { showSuccessToastMessage = null }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.5.dp, CalTrackColors.AccentGreen)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = "Done", tint = Color(0xFF10B981), modifier = Modifier.size(44.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Berhasil Dicatat!", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(showSuccessToastMessage!!, color = CalTrackColors.TextMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
                    Spacer(modifier = Modifier.height(18.dp))

                    Button(
                        onClick = {
                            showSuccessToastMessage = null
                            navController.navigate(CalTrackRoutes.DASHBOARD) {
                                popUpTo(CalTrackRoutes.DASHBOARD) { inclusive = true }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Kembali ke Dashboard", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // SIMULATED INTERACTIVE VOICE LOG DIALOG (Feature 2 helper)
    if (isVoiceLogChosen) {
        Dialog(onDismissRequest = { isVoiceLogChosen = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                modifier = Modifier.fillMaxWidth().padding(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Voice Assistant CalTrack 🎙️", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Katakan apa yang Anda makan, asisten memetakan nutrisinya secara otomatis.", color = CalTrackColors.TextMuted, fontSize = 11.sp, textAlign = TextAlign.Center)

                    Spacer(modifier = Modifier.height(16.dp))

                    // Pulse Circle Microphone Visual
                    Box(
                        modifier = Modifier
                            .size(70.dp)
                            .background(CalTrackColors.LightGreen, CircleShape)
                            .border(1.5.dp, CalTrackColors.AccentGreen, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Mic, contentDescription = "Active Mic", tint = CalTrackColors.AccentGreen, modifier = Modifier.size(32.dp))
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Quick spoken suggestion options
                    Text("Pilih atau ketik ungkapan suara:", color = CalTrackColors.TextWhite, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))

                    val quickVoicePhrases = listOf(
                        "Tadi pagi makan 1 piring Nasi Putih dengan Telur Rebus",
                        "Makan malam Daging Sapi Panggang dan satu buah Pisang Ambon",
                        "Soto Ayam Lamongan Lengkap pas makan siang barusan"
                    )

                    quickVoicePhrases.forEach { phrase ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(CalTrackColors.DeepSlate)
                                .clickable { simulatedVoiceInput = phrase }
                                .padding(8.dp)
                        ) {
                            Text(phrase, color = CalTrackColors.TextMuted, fontSize = 11.sp, lineHeight = 14.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = simulatedVoiceInput,
                        onValueChange = { simulatedVoiceInput = it },
                        label = { Text("Transkrip Ucapan") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = CalTrackColors.TextWhite,
                            unfocusedTextColor = CalTrackColors.TextWhite
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    if (isVoiceProcessing) {
                        CircularProgressIndicator(color = CalTrackColors.AccentGreen, modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    parsedVoiceResult?.let { result ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CalTrackColors.DeepSlate),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Hasil Pemetaan AI: ✅", color = CalTrackColors.AccentGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(result.foodName, color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text("Estimasi Porsi: ${Math.round(result.portionGram)}g \nKalori: ${Math.round(result.calories)} kkal | P: ${result.proteinG}g | K: ${result.carbsG}g", color = CalTrackColors.TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { isVoiceLogChosen = false }) {
                            Text("Batal", color = CalTrackColors.TextWhite, fontSize = 12.sp)
                        }

                        Row {
                            if (simulatedVoiceInput.isNotEmpty() && parsedVoiceResult == null) {
                                Button(
                                    onClick = {
                                        isVoiceProcessing = true
                                        // Simple logical rule keyword matching to generate relevant food metrics simulation
                                        val lowercasePhrase = simulatedVoiceInput.lowercase()
                                        parsedVoiceResult = when {
                                            lowercasePhrase.contains("daging") && lowercasePhrase.contains("pisang") -> {
                                                ScaledFoodItem("Daging Sapi Panggang & Pisang Ambon", 240f, 370f, 29.5f, 16.3f, 28f, 1f)
                                            }
                                            lowercasePhrase.contains("nasi") && lowercasePhrase.contains("telur") -> {
                                                ScaledFoodItem("Nasi Putih & Telur Rebus Kukus", 210f, 273f, 9.5f, 5.9f, 44.6f, 1f)
                                            }
                                            lowercasePhrase.contains("soto") -> {
                                                ScaledFoodItem("Soto Ayam Lamongan Lengkap", 350f, 320f, 22f, 11f, 26f, 1f)
                                            }
                                            else -> {
                                                ScaledFoodItem("Log Makro Suara Kombinasi", 200f, 250f, 10f, 6f, 35f, 1f)
                                            }
                                        }
                                        isVoiceProcessing = false
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                                    modifier = Modifier.padding(end = 4.dp)
                                ) {
                                    Text("Proses AI", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            if (parsedVoiceResult != null) {
                                Button(
                                    onClick = {
                                        val p = parsedVoiceResult!!
                                        viewModel.addManualFood(
                                            p.foodName,
                                            mealTypeSelection,
                                            p.portionGram,
                                            p.calories,
                                            p.proteinG,
                                            p.fatG,
                                            p.carbsG
                                        ) {
                                            isVoiceLogChosen = false
                                            showSuccessToastMessage = "\"${p.foodName}\" berhasil ditambahkan via Voice Log!"
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
                                ) {
                                    Text("Simpan Ke Log", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // SIMULATED INTERACTIVE BARCODE SCAN DIALOG (Feature 2 barcode)
    if (isBarcodeScanChosen) {
        Dialog(onDismissRequest = { isBarcodeScanChosen = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                modifier = Modifier.fillMaxWidth().padding(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Barcode Scanner CalTrack 🔍", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Arahkan lensa kamera atau pilih produk untuk log kalori kemasan terverifikasi resmi.", color = CalTrackColors.TextMuted, fontSize = 11.sp, textAlign = TextAlign.Center)

                    Spacer(modifier = Modifier.height(14.dp))

                    // Simulated Camera Scanning Window with anim-friendly red laser line
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp)
                            .background(Color.Black, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.QrCodeScanner, contentDescription = "Active scanning lens", tint = Color.LightGray, modifier = Modifier.size(54.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("MODEL AKTIF CAMERA LENS", color = Color.Gray, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }

                        // Simulated Red laser scanner frame line
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.85f)
                                .height(2.dp)
                                .background(Color.Red)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text("Katalog Barcode Terdeteksi:", color = CalTrackColors.TextWhite, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))

                    // List of popular product barcodes to click & simulate scans!
                    val scannedProducts = listOf(
                        Triple("Indomie Mie Goreng Spesial", "899886620022", ScaledFoodItem("Indomie Mie Goreng", 85f, 380f, 8f, 14f, 54f, 1f)),
                        Triple("Ultra Milk Susu Cokelat UHT", "899100112040", ScaledFoodItem("Ultra Milk Susu Cokelat", 250f, 190f, 7f, 5f, 29f, 1f)),
                        Triple("Oreo Sandwich Cookie Double", "762221081541", ScaledFoodItem("Oreo Sandwich Cookie", 38f, 180f, 2f, 7f, 25f, 1f)),
                        Triple("Yakult Yogurt Probio", "899534911003", ScaledFoodItem("Yakult Probiotik Botol", 65f, 50f, 0.8f, 0.1f, 12f, 1f))
                    )

                    scannedProducts.forEach { (brandName, bNum, itemObj) ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(CalTrackColors.DeepSlate)
                                .clickable { selectedScannedBarcodeResult = itemObj }
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(brandName, color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Text("UPC: ${bNum} • Terverifikasi", color = CalTrackColors.TextMuted, fontSize = 10.sp)
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(CalTrackColors.LightGreen)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text("Scan", color = CalTrackColors.AccentGreen, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    selectedScannedBarcodeResult?.let { res ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CalTrackColors.LightGreen),
                            border = BorderStroke(1.dp, CalTrackColors.AccentGreen.copy(0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Terdeteksi: ${res.foodName} 🎉", color = CalTrackColors.AccentGreen, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Porsi Kemasan: ${Math.round(res.portionGram)}g", color = CalTrackColors.TextWhite, fontSize = 11.sp)
                                Text("Energi: ${Math.round(res.calories)} kkal\nProtein: ${res.proteinG}g | Lemak: ${res.fatG}g | Karbo: ${res.carbsG}g", color = CalTrackColors.TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { isBarcodeScanChosen = false }) {
                            Text("Batal", color = CalTrackColors.TextWhite, fontSize = 12.sp)
                        }

                        if (selectedScannedBarcodeResult != null) {
                            Button(
                                onClick = {
                                    val b = selectedScannedBarcodeResult!!
                                    viewModel.addManualFood(
                                        b.foodName,
                                        mealTypeSelection,
                                        b.portionGram,
                                        b.calories,
                                        b.proteinG,
                                        b.fatG,
                                        b.carbsG
                                    ) {
                                        isBarcodeScanChosen = false
                                        showSuccessToastMessage = "Kemasan \"${b.foodName}\" berhasil ter-log!"
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen)
                            ) {
                                Text("Konfirmasi Masuk Log", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    // MANUAL LOG ENTRY STEP POPUP DIALOG
    if (isManualEntryChosen) {
        Dialog(onDismissRequest = { isManualEntryChosen = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Tambah Item Kustom manual 📝", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(14.dp))

                    OutlinedTextField(
                        value = mName,
                        onValueChange = { mName = it },
                        label = { Text("Nama Makanan / Minuman") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = CalTrackColors.TextWhite,
                            unfocusedTextColor = CalTrackColors.TextWhite
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = mGrams,
                            onValueChange = { mGrams = it },
                            label = { Text("Porsi (g)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = CalTrackColors.TextWhite,
                                unfocusedTextColor = CalTrackColors.TextWhite
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = mCals,
                            onValueChange = { mCals = it },
                            label = { Text("Kalori (Kkal)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = CalTrackColors.TextWhite,
                                unfocusedTextColor = CalTrackColors.TextWhite
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = mPro,
                            onValueChange = { mPro = it },
                            label = { Text("Protein (g)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = CalTrackColors.TextWhite,
                                unfocusedTextColor = CalTrackColors.TextWhite
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = mFat,
                            onValueChange = { mFat = it },
                            label = { Text("Lemak (g)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = CalTrackColors.TextWhite,
                                unfocusedTextColor = CalTrackColors.TextWhite
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = mCarbs,
                            onValueChange = { mCarbs = it },
                            label = { Text("Karbo (g)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = CalTrackColors.TextWhite,
                                unfocusedTextColor = CalTrackColors.TextWhite
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { isManualEntryChosen = false }) {
                            Text("Batal", color = CalTrackColors.TextWhite)
                        }

                        Button(
                            onClick = {
                                if (mName.isNotEmpty()) {
                                    viewModel.addManualFood(
                                        mName,
                                        mealTypeSelection,
                                        mGrams.toFloatOrNull() ?: 150f,
                                        mCals.toFloatOrNull() ?: 320f,
                                        mPro.toFloatOrNull() ?: 12f,
                                        mFat.toFloatOrNull() ?: 8f,
                                        mCarbs.toFloatOrNull() ?: 45f
                                    ) {
                                        isManualEntryChosen = false
                                        showSuccessToastMessage = "\"${mName}\" berhasil ditambahkan secara kustom!"
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen)
                        ) {
                            Text("Rekam Log", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

// Extension to scale safety calculation
fun ScaledFoodItem.calculateConfidence(): ScaledFoodItem = this

// --- Screen 7: Profile & Settings ---
@Composable
fun ProfileScreen(navController: NavHostController, viewModel: CalTrackViewModel) {
    val profile by viewModel.profileState.collectAsState()
    var isEditingWeight by remember { mutableStateOf(false) }
    var weightInput by remember { mutableStateOf(profile.weight.toString()) }

    Scaffold(
        containerColor = CalTrackColors.DeepSlate,
        bottomBar = { CalTrackBottomBar(navController, CalTrackRoutes.PROFILE) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(20.dp))

            // User Profile avatar mock
            Box(
                modifier = Modifier
                    .size(90.dp)
                    .background(CalTrackColors.CardSlate, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Person,
                    contentDescription = "User Avatar",
                    tint = CalTrackColors.AccentGreen,
                    modifier = Modifier.size(44.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("Akun Lokal CalTrack AI", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Pencatatan on-device / 100% offline-first", color = CalTrackColors.TextMuted, fontSize = 11.sp)

            Spacer(modifier = Modifier.height(24.dp))

            // Profil Data Cards
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Informasi Fisik Tubuh", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(12.dp))

                    ProfileDataItem("Jenis Kelamin", profile.gender)
                    ProfileDataItem("Tinggi Badan", "${Math.round(profile.height)} cm")
                    ProfileDataItem("Berat Badan", "${profile.weight} kg")
                    ProfileDataItem("Tingkat Aktivitas", profile.activityLevel)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Daily Targets Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Target Harian Hasil TDEE", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(12.dp))

                    ProfileDataItem("Target Kalori", "${Math.round(profile.calorieTarget)} Kkal")
                    ProfileDataItem("Target Protein", "${Math.round(profile.proteinTarget)} gram")
                    ProfileDataItem("Target Lemak", "${Math.round(profile.fatTarget)} gram")
                    ProfileDataItem("Target Karbohidrat", "${Math.round(profile.carbsTarget)} gram")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Direct actions (e.g. adjust current weight to trigger recalculation!)
            Button(
                onClick = { isEditingWeight = true },
                colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Icon(Icons.Filled.Edit, contentDescription = "Edit berat", tint = CalTrackColors.DeepSlate)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Sesuaikan Berat Tubuh (Hitung Ulang TDEE)", color = CalTrackColors.DeepSlate, fontWeight = FontWeight.Bold)
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Danger resets
            OutlinedButton(
                onClick = {
                    // Force redirect to onboarding step
                    viewModel.saveProfile(70f, 170f, 25, "Laki-laki", "Cukup Aktif", "Maintain Weight (Healthy)") {
                        navController.navigate(CalTrackRoutes.ONBOARDING) {
                            popUpTo(0)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, Color(0xFFEF4444)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444))
            ) {
                Text("Reset Semua Parameter & Log")
            }
        }
    }

    // Editing weight pop-up dialog
    if (isEditingWeight) {
        Dialog(onDismissRequest = { isEditingWeight = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CalTrackColors.CardSlate),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Ketik Berat Badan Baru (kg)", color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = weightInput,
                        onValueChange = { weightInput = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = CalTrackColors.TextWhite,
                            unfocusedTextColor = CalTrackColors.TextWhite,
                            focusedBorderColor = CalTrackColors.AccentGreen,
                            unfocusedBorderColor = Color(0xFFE2E8F0)
                        )
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { isEditingWeight = false }) {
                            Text("Batal", color = CalTrackColors.TextMuted)
                        }

                        Button(
                            onClick = {
                                val newWeight = weightInput.toFloatOrNull() ?: profile.weight
                                viewModel.saveProfile(
                                    weight = newWeight,
                                    height = profile.height,
                                    age = profile.age,
                                    gender = profile.gender,
                                    activityLevel = profile.activityLevel,
                                    goal = "Maintain Weight (Healthy)"
                                ) {
                                    isEditingWeight = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CalTrackColors.AccentGreen)
                        ) {
                            Text("Simpan", color = CalTrackColors.DeepSlate)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ProfileDataItem(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = CalTrackColors.TextMuted, fontSize = 13.sp)
        Text(value, color = CalTrackColors.TextWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

// --- Dynamic Canvas custom illustrator representation of Food Types ---
@Composable
fun colorOfFoodType(key: String): Color {
    return when (key) {
        "logo" -> CalTrackColors.AccentGreen
        "food_nasi_goreng" -> CalTrackColors.CalorieGold
        "food_rendang" -> Color(0xFFB45309)
        "food_gado_gado" -> Color(0xFF047857)
        "food_sate" -> CalTrackColors.FatOrange
        "food_roti_bakar" -> Color(0xFFF97316)
        else -> CalTrackColors.TextMuted
    }
}

@Composable
fun FoodTypeImage(color: Color, contentDescription: String, modifier: Modifier) {
    Box(
        modifier = modifier
            .background(color.copy(alpha = 0.12f), CircleShape)
            .border(1.dp, color.copy(alpha = 0.25f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Restaurant,
            contentDescription = contentDescription,
            tint = color,
            modifier = Modifier.size(20.dp)
        )
    }
}
