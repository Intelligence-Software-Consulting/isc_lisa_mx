package mx.com.iscit.lisamx

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.data.ContractStore
import mx.com.iscit.lisamx.data.ContributionStore
import mx.com.iscit.lisamx.data.FeatureFlags
import mx.com.iscit.lisamx.data.Settings
import mx.com.iscit.lisamx.data.VocabularyCatalogStore
import mx.com.iscit.lisamx.platform.auth.AuthManager
import mx.com.iscit.lisamx.platform.support.TipStore
import java.lang.ref.WeakReference

/** Aplicación: crea una sola vez los contratos, ajustes, sesión y almacenes (como `LisaMxApp.swift`). */
class LisaApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(container.activityTracker)
        container.appScope.launch {
            if (FeatureFlags.CONTRIBUTE) container.auth.restore()
            container.vocabulary.refresh()
        }
        if (FeatureFlags.SUPPORT_TIPS) container.tips.refresh()
    }
}

class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val activityTracker = ActivityTracker()

    /** Un contrato roto es un error de empaquetado: se prefiere fallar al abrir. */
    val contracts: ContractStore = ContractStore.load(app)
    val settings = Settings(app)
    val auth = AuthManager(app, activityTracker)
    val contributions = ContributionStore(app, auth)
    val vocabulary = VocabularyCatalogStore(app)
    val tips by lazy { TipStore(app, appScope) }
}

/** La actividad visible, para abrir el selector de cuentas de Google desde fuera de la UI. */
class ActivityTracker : Application.ActivityLifecycleCallbacks {
    private var current: WeakReference<Activity>? = null
    val activity: Activity? get() = current?.get()

    override fun onActivityResumed(activity: Activity) { current = WeakReference(activity) }
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) { current = WeakReference(activity) }
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) { if (current?.get() === activity) current = null }
}

@Composable
fun rememberContainer(): AppContainer = (LocalContext.current.applicationContext as LisaApp).container
