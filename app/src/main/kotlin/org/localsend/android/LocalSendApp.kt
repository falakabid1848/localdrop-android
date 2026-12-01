package org.localsend.android

import android.app.Application
import org.localsend.android.ads.ConsentManager
import org.localsend.android.ads.InterstitialAdManager
import org.localsend.android.ads.RewardedAdManager
import org.localsend.android.crypto.TlsCertManager
import org.localsend.android.data.SettingsRepository
import org.localsend.android.network.DiscoveryEngine
import org.localsend.android.network.LocalSendClient
import org.localsend.android.network.TransferCoordinator

class LocalSendApp : Application() {

    lateinit var tlsCertManager: TlsCertManager
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var client: LocalSendClient
        private set

    lateinit var discoveryEngine: DiscoveryEngine
        private set

    lateinit var coordinator: TransferCoordinator
        private set

    lateinit var consentManager: ConsentManager
        private set

    lateinit var rewardedAdManager: RewardedAdManager
        private set

    lateinit var interstitialAdManager: InterstitialAdManager
        private set

    override fun onCreate() {
        super.onCreate()
        tlsCertManager = TlsCertManager(this)
        settingsRepository = SettingsRepository(this, tlsCertManager.certificateFingerprint)
        client = LocalSendClient(this, tlsCertManager)
        discoveryEngine = DiscoveryEngine(this, settingsRepository, client)
        coordinator = TransferCoordinator(
            context = this,
            settingsRepository = settingsRepository,
            tlsCertManager = tlsCertManager,
            client = client,
            discoveryEngine = discoveryEngine
        )
        consentManager = ConsentManager(this)
        rewardedAdManager = RewardedAdManager(this)
        interstitialAdManager = InterstitialAdManager(this)
    }
}
