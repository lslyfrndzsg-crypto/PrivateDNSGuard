package com.privatednsguard

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.privatednsguard.data.repository.AppBlockerRepository
import com.privatednsguard.data.repository.DnsGuardRepository
import com.privatednsguard.data.security.SecurityManager
import com.privatednsguard.ui.MainScreen
import com.privatednsguard.ui.components.PinAuthDialog
import com.privatednsguard.ui.theme.DarkBackground
import com.privatednsguard.ui.theme.PrivateDNSGuardTheme

class MainActivity : FragmentActivity() {

    private lateinit var repository: DnsGuardRepository
    private lateinit var appBlockerRepository: AppBlockerRepository
    private lateinit var securityManager: SecurityManager
    private var isAppUnlocked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        repository = DnsGuardRepository.getInstance(this)
        appBlockerRepository = AppBlockerRepository.getInstance(this)
        securityManager = SecurityManager(this)
        isAppUnlocked = !securityManager.isPinSet()

        requestEssentialPermissions()

        setContent {
            PrivateDNSGuardTheme {
                if (!isAppUnlocked && securityManager.isPinSet()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(DarkBackground)
                    ) {
                        PinAuthDialog(
                            title = "PrivateDNS Guard Locked",
                            subtitle = "Authenticate to access settings and protection controls",
                            securityManager = securityManager,
                            onSuccess = { isAppUnlocked = true },
                            onDismiss = { finish() },
                            onBiometricRequested = { triggerBiometricPrompt { isAppUnlocked = true } }
                        )
                    }
                } else {
                    MainScreen(
                        repository = repository,
                        appBlockerRepository = appBlockerRepository,
                        securityManager = securityManager,
                        context = this
                    )
                }
            }
        }
    }

    private fun requestEssentialPermissions() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1002)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!securityManager.isPinSet()) {
            isAppUnlocked = true
        }
        repository.refreshState()
        appBlockerRepository.refreshState()
        com.privatednsguard.shizuku.ShizukuManager.checkAndUpdate()
        if (repository.policyState.value.isGuardEnabled) {
            if (com.privatednsguard.service.PrivateDnsWatchdogService.isRunning) {
                com.privatednsguard.service.PrivateDnsWatchdogService.update(this)
            } else {
                com.privatednsguard.service.PrivateDnsWatchdogService.start(this, reportIfBlocked = false)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Auto-relock whenever the app moves to background so Recents cannot bypass Master PIN
        if (!isChangingConfigurations && securityManager.isPinSet()) {
            isAppUnlocked = false
        }
    }

    private fun triggerBiometricPrompt(onSuccess: () -> Unit) {
        if (!securityManager.isBiometricEnabled() || !securityManager.isBiometricSupported(this)) return

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess()
            }
        })

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock PrivateDNS Guard")
            .setSubtitle("Confirm identity to access guard controls")
            .setNegativeButtonText("Use PIN")
            .build()

        prompt.authenticate(promptInfo)
    }
}
