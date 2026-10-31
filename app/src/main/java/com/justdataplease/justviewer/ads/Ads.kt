package com.justdataplease.justviewer.ads

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.VideoOptions
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.justdataplease.justviewer.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The free version's ads, as in Just a Toolbox:
 *  - Google's consent form first, where the law asks for one (EU, UK).
 *  - One native card above the timeline and the albums, marked Ad and styled
 *    like the app.
 *  - A full-screen ad at most once every [FULL_SCREEN_GAP_MS], and only at a
 *    natural break (closing a photo or leaving an album), never over a photo,
 *    a video or a slideshow.
 * Buyers of Remove ads get none of it: [disable] drops everything.
 */
object Ads {
    private const val FULL_SCREEN_GAP_MS = 5 * 60_000L
    /** Google's ads expire after an hour; fetch new ones a little before. */
    private const val MAX_AGE_MS = 50 * 60_000L
    private const val CARDS = 1

    private val _cards = MutableStateFlow<List<NativeAd>>(emptyList())
    /** Native ads for the Photos and Albums tabs. */
    val cards: StateFlow<List<NativeAd>> = _cards.asStateFlow()

    private val _privacyOptions = MutableStateFlow(false)
    /** The user is entitled to change their consent later (EU, UK): show a link. */
    val privacyOptions: StateFlow<Boolean> = _privacyOptions.asStateFlow()

    private var enabled = false
    private var consentAsked = false
    private var initialized = false
    private var cardsLoadedAt = 0L
    private var loadingCards = false

    private var fullScreen: InterstitialAd? = null
    private var fullScreenLoadedAt = 0L
    private var loadingFullScreen = false
    /** Counts from app start too, so nobody gets one in their first five minutes. */
    private var lastFullScreenAt = SystemClock.elapsedRealtime()

    /** Call from the activity once it's showing. Does nothing once ads are removed. */
    fun start(activity: Activity, adsRemoved: Boolean) {
        if (adsRemoved) {
            disable()
            return
        }
        enabled = true
        val consent = UserMessagingPlatform.getConsentInformation(activity)
        if (!consentAsked) {
            consentAsked = true
            consent.requestConsentInfoUpdate(
                activity,
                ConsentRequestParameters.Builder().build(),
                {
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                        _privacyOptions.value =
                            consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
                        if (consent.canRequestAds()) initialize(activity.applicationContext)
                    }
                },
                { if (consent.canRequestAds()) initialize(activity.applicationContext) },
            )
        }
        // Consent given in an earlier session: no need to wait for the update.
        if (consent.canRequestAds()) initialize(activity.applicationContext)
    }

    private fun initialize(context: Context) {
        if (!enabled) return
        if (!initialized) {
            initialized = true
            MobileAds.initialize(context) { refresh(context) }
        } else {
            refresh(context)
        }
    }

    /** Brings ads up to date; call when the photo grid shows. */
    fun refresh(context: Context) {
        if (!enabled || !initialized) return
        val now = SystemClock.elapsedRealtime()
        if (!loadingCards && (_cards.value.isEmpty() || now - cardsLoadedAt > MAX_AGE_MS)) loadCards(context)
        if (fullScreen != null && now - fullScreenLoadedAt > MAX_AGE_MS) fullScreen = null
        if (fullScreen == null) loadFullScreen(context)
    }

    private fun loadCards(context: Context) {
        loadingCards = true
        val fresh = ArrayList<NativeAd>()
        val options = NativeAdOptions.Builder()
            .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
            .setMediaAspectRatio(NativeAdOptions.NATIVE_MEDIA_ASPECT_RATIO_SQUARE)
            .setVideoOptions(VideoOptions.Builder().setStartMuted(true).build())
            .build()
        lateinit var loader: AdLoader
        // Once the whole batch is in, swap it for the old one in one go.
        fun finish() {
            if (loader.isLoading) return
            if (fresh.isNotEmpty() && enabled) {
                _cards.value.forEach { it.destroy() }
                _cards.value = fresh.toList()
                cardsLoadedAt = SystemClock.elapsedRealtime()
            }
            loadingCards = false
        }
        loader = AdLoader.Builder(context, BuildConfig.ADMOB_NATIVE_ID)
            .forNativeAd { ad ->
                if (enabled) fresh += ad else ad.destroy()
                finish()
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) = finish()
            })
            .withNativeAdOptions(options)
            .build()
        loader.loadAds(AdRequest.Builder().build(), CARDS)
    }

    private fun loadFullScreen(context: Context) {
        if (loadingFullScreen || !enabled) return
        loadingFullScreen = true
        InterstitialAd.load(context, BuildConfig.ADMOB_INTERSTITIAL_ID, AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) {
                loadingFullScreen = false
                if (!enabled) return
                fullScreen = ad
                fullScreenLoadedAt = SystemClock.elapsedRealtime()
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                loadingFullScreen = false
            }
        })
    }

    /**
     * A natural break: the user just closed a photo or left an album. Shows the
     * full-screen ad only if five minutes have passed since the last one.
     */
    fun atBreak(activity: Activity) {
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        val ad = fullScreen
        if (ad == null || now - fullScreenLoadedAt > MAX_AGE_MS) {
            fullScreen = null
            loadFullScreen(activity.applicationContext)
            return
        }
        if (now - lastFullScreenAt < FULL_SCREEN_GAP_MS) return
        fullScreen = null
        lastFullScreenAt = now
        val context = activity.applicationContext
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                lastFullScreenAt = SystemClock.elapsedRealtime()
                loadFullScreen(context)
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) = loadFullScreen(context)
        }
        ad.show(activity)
    }

    /**
     * Lets the user change their ad consent (shown only where that's required).
     * Once the form closes, what depends on the consent follows the new choice:
     * whether the link still shows, and the ads, reloaded under it.
     */
    fun showPrivacyOptions(activity: Activity) {
        val context = activity.applicationContext
        UserMessagingPlatform.showPrivacyOptionsForm(activity) {
            val consent = UserMessagingPlatform.getConsentInformation(context)
            _privacyOptions.value =
                consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
            if (!enabled) return@showPrivacyOptionsForm
            dropLoaded()
            if (consent.canRequestAds()) initialize(context)
        }
    }

    /** Frees the ads loaded so far, so the next ones are requested afresh. */
    private fun dropLoaded() {
        _cards.value.forEach { it.destroy() }
        _cards.value = emptyList()
        cardsLoadedAt = 0L
        fullScreen = null
    }

    /** The user bought Remove ads: no more ads, and free what's loaded. */
    fun disable() {
        enabled = false
        dropLoaded()
    }
}
