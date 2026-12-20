package mx.com.iscit.lisamx

import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import mx.com.iscit.lisamx.ui.contribute.ContributeScreen
import mx.com.iscit.lisamx.ui.contribute.ContributionTarget
import mx.com.iscit.lisamx.ui.contribute.MyContributionScreen
import mx.com.iscit.lisamx.ui.contribute.RecordTakeScreen
import mx.com.iscit.lisamx.ui.contribute.SuggestWordScreen
import mx.com.iscit.lisamx.ui.contribute.WordPickerScreen
import mx.com.iscit.lisamx.ui.diagnostics.ParityScreen
import mx.com.iscit.lisamx.ui.home.HomeDestination
import mx.com.iscit.lisamx.ui.home.HomeScreen
import mx.com.iscit.lisamx.ui.home.WelcomeSplash
import mx.com.iscit.lisamx.ui.info.AboutScreen
import mx.com.iscit.lisamx.ui.info.PrivacyScreen
import mx.com.iscit.lisamx.ui.info.SettingsScreen
import mx.com.iscit.lisamx.ui.info.SupportScreen
import mx.com.iscit.lisamx.ui.onboarding.OnboardingScreen
import mx.com.iscit.lisamx.ui.practice.PracticeScreen
import mx.com.iscit.lisamx.ui.recognize.RecognizeScreen
import mx.com.iscit.lisamx.ui.theme.Brand
import mx.com.iscit.lisamx.ui.theme.LisaTheme
import mx.com.iscit.lisamx.ui.vocabulary.VocabularyScreen

/** Una sola actividad. Todo en vertical salvo Reconocer y Grabar tomas, que fijan su orientación. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_LisaMx)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setContent { LisaTheme { LisaRoot() } }
    }
}

private object Routes {
    const val HOME = "home"
    const val RECOGNIZE = "recognize?practice={practice}"
    const val PRACTICE = "practice"
    const val VOCABULARY = "vocabulary"
    const val ABOUT = "about"
    const val PRIVACY = "privacy"
    const val SUPPORT = "support"
    const val SETTINGS = "settings"
    const val PARITY = "parity"
    const val CONTRIBUTE = "contribute"
    const val RECORD = "record?label={label}&sid={sid}&word={word}"
    const val WORD_PICKER = "word-picker"
    const val SUGGEST = "suggest"
    const val MY_CONTRIBUTION = "my-contribution"

    fun recognize(practice: Int? = null) = "recognize?practice=${practice ?: -1}"
    fun record(t: ContributionTarget) = when (t) {
        is ContributionTarget.Word -> "record?label=${Uri.encode(t.label)}&sid=&word="
        is ContributionTarget.Suggestion -> "record?label=&sid=${Uri.encode(t.id)}&word=${Uri.encode(t.word)}"
    }
}

@Composable
private fun LisaRoot() {
    val container = rememberContainer()
    val settings = container.settings
    var showWelcome by rememberSaveable { mutableStateOf(true) }

    Box(Modifier.fillMaxSize().background(Brand.black)) {
        when {
            showWelcome -> WelcomeSplash { showWelcome = false }
            !settings.onboardingDone -> OnboardingScreen { settings.onboardingDone = true }
            else -> LisaNavHost(rememberNavController())
        }
    }
}

@Composable
private fun LisaNavHost(nav: NavHostController) {
    fun back() { nav.popBackStack() }
    /** Grabar sustituye a la pantalla de búsqueda o propuesta (como el `dismiss()` + grabar de iOS). */
    fun record(t: ContributionTarget, replacing: String? = null) {
        nav.navigate(Routes.record(t)) { if (replacing != null) popUpTo(replacing) { inclusive = true } }
    }

    NavHost(nav, startDestination = Routes.HOME, enterTransition = { fadeIn() }, exitTransition = { fadeOut() }) {
        composable(Routes.HOME) {
            HomeScreen { d ->
                nav.navigate(when (d) {
                    HomeDestination.RECOGNIZE -> Routes.recognize()
                    HomeDestination.PRACTICE -> Routes.PRACTICE
                    HomeDestination.CONTRIBUTE -> Routes.CONTRIBUTE
                    HomeDestination.VOCABULARY -> Routes.VOCABULARY
                    HomeDestination.ABOUT -> Routes.ABOUT
                    HomeDestination.PRIVACY -> Routes.PRIVACY
                    HomeDestination.SUPPORT -> Routes.SUPPORT
                    HomeDestination.SETTINGS -> Routes.SETTINGS
                })
            }
        }
        composable(Routes.RECOGNIZE, arguments = listOf(navArgument("practice") { type = NavType.IntType; defaultValue = -1 })) { entry ->
            val idx = entry.arguments?.getInt("practice")?.takeIf { it >= 0 }
            RecognizeScreen(practiceTargetIndex = idx, onClose = ::back)
        }
        composable(Routes.PRACTICE) { PracticeScreen(onBack = ::back, onPick = { nav.navigate(Routes.recognize(it)) }) }
        composable(Routes.VOCABULARY) { VocabularyScreen(onBack = ::back) }
        composable(Routes.ABOUT) { AboutScreen(onBack = ::back) }
        composable(Routes.PRIVACY) { PrivacyScreen(onBack = ::back) }
        composable(Routes.SUPPORT) { SupportScreen(onBack = ::back) }
        composable(Routes.SETTINGS) { SettingsScreen(onBack = ::back, onReplayOnboarding = {}, onOpenParity = { nav.navigate(Routes.PARITY) }) }
        composable(Routes.PARITY) { ParityScreen(onBack = ::back) }
        composable(Routes.CONTRIBUTE) {
            ContributeScreen(
                onBack = ::back,
                onRecord = { record(it) },
                onPickWord = { nav.navigate(Routes.WORD_PICKER) },
                onSuggest = { nav.navigate(Routes.SUGGEST) },
                onMyContribution = { nav.navigate(Routes.MY_CONTRIBUTION) },
            )
        }
        composable(Routes.WORD_PICKER) { WordPickerScreen(onBack = ::back, onPick = { record(ContributionTarget.Word(it), Routes.WORD_PICKER) }) }
        composable(Routes.SUGGEST) { SuggestWordScreen(onBack = ::back, onRecord = { record(it, Routes.SUGGEST) }) }
        composable(Routes.MY_CONTRIBUTION) { MyContributionScreen(onBack = ::back, onLeft = ::back) }
        composable(
            Routes.RECORD,
            arguments = listOf(
                navArgument("label") { type = NavType.StringType; defaultValue = "" },
                navArgument("sid") { type = NavType.StringType; defaultValue = "" },
                navArgument("word") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val a = entry.arguments
            val label = a?.getString("label").orEmpty()
            val target = if (label.isNotEmpty()) ContributionTarget.Word(label)
            else ContributionTarget.Suggestion(a?.getString("sid").orEmpty(), a?.getString("word").orEmpty())
            RecordTakeScreen(target, onClose = ::back)
        }
    }
}
