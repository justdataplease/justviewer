package com.justdataplease.justviewer.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import com.justdataplease.justviewer.R

/** A Google native ad drawn as one of the app's own cards (see native_ad_card.xml), with a way to remove ads below it. */
@Composable
fun NativeAdCard(ad: NativeAd, onRemoveAds: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { context ->
                (LayoutInflater.from(context).inflate(R.layout.native_ad_card, null) as NativeAdView).apply {
                    mediaView = findViewById<MediaView>(R.id.ad_media).also { it.clipToOutline = true }
                    headlineView = findViewById(R.id.ad_headline)
                    bodyView = findViewById(R.id.ad_body)
                    advertiserView = findViewById(R.id.ad_advertiser)
                    callToActionView = findViewById(R.id.ad_call_to_action)
                }
            },
            update = { view -> view.show(ad) },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRemoveAds, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text("Remove ads", color = ColorSchemeAccent, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private fun NativeAdView.show(ad: NativeAd) {
    (headlineView as TextView).text = ad.headline
    (bodyView as TextView).apply {
        text = ad.body
        visibility = if (ad.body.isNullOrBlank()) View.GONE else View.VISIBLE
    }
    (advertiserView as TextView).text = ad.advertiser ?: ad.store ?: ""
    (callToActionView as TextView).apply {
        text = ad.callToAction
        visibility = if (ad.callToAction.isNullOrBlank()) View.GONE else View.VISIBLE
    }
    mediaView?.apply {
        mediaContent = ad.mediaContent
        visibility = if (ad.mediaContent == null) View.GONE else View.VISIBLE
    }
    setNativeAd(ad)
}
