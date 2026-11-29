package com.debloattv.app;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What the DNS sinkhole answers NXDOMAIN for, in two independent groups:
 *
 * <ul>
 *   <li><b>Telemetry</b> - device metrics, measurement and first-party tracking. Always blocked.</li>
 *   <li><b>In-app ads</b> - the ad networks mobile and TV apps embed (AppLovin, Unity, ironSource,
 *       Vungle, Chartboost, AdColony, Google ads, Amazon ads, MoPub, Pangle, ...). Blocked only
 *       while the user keeps "Block ads inside apps" on.</li>
 * </ul>
 *
 * Suffixes also match subdomains, so one entry covers every regional host of a network. Content
 * CDNs are deliberately absent: ads that are served from the same host as the video itself cannot
 * be separated by DNS, and blocking those would break playback.
 */
public final class Blocklist {

    /** Device telemetry, measurement and first-party tracking. */
    private static final String[] TELEMETRY = {
            // Amazon device telemetry / metrics
            "device-metrics-us.amazon.com",
            "device-metrics-us-2.amazon.com",
            "device-metrics-us-3.amazon.com",
            "device-metrics-eu.amazon.com",
            "device-metrics-fe.amazon.com",
            "fls-na.amazon.com",
            "fls-eu.amazon.com",
            "unagi.amazon.com",
            "unagi-na.amazon.com",
            "msmetrics.amazon.com",
            "mas-ext.amazon.com",
            "metrics.amazon.com",
            "aax-us-east.amazon-adsystem.com",
            "aax-eu.amazon-adsystem.com",
            "mads.amazon.com",
            // Measurement and analytics
            "google-analytics.com",
            "app-measurement.com",
            "crashlytics.com",
            "scorecardresearch.com",
            "adsystem.com",
            "adjust.com",
            "appsflyer.com",
            "kochava.com",
            "singular.net",
            "branch.io",
            "umeng.com",
            "bugsnag.com",
            "newrelic.com",
            "mixpanel.com",
            "amplitude.com",
            "segment.io",
            "hotjar.com",
            "moatads.com",
            "qualtrics.com",
            "doubleverify.com",
            "iasds01.com",
    };

    /** Ad networks that apps and games call to fetch and report ads. */
    private static final String[] APP_ADS = {
            // Google advertising
            "doubleclick.net",
            "googleadservices.com",
            "googlesyndication.com",
            "googletagservices.com",
            "googletagmanager.com",
            "adservice.google.com",
            "ads.google.com",
            "pagead2.googlesyndication.com",
            // Amazon advertising
            "amazon-adsystem.com",
            "aax.amazon-adsystem.com",
            "aax-fe.amazon-adsystem.com",
            "aax-us.amazon-adsystem.com",
            "ads.amazon.com",
            "aan.amazon.com",
            // Facebook / Meta Audience Network (not graph.facebook.com: that is login)
            "an.facebook.com",
            "ads.facebook.com",
            // AppLovin / SparkLabs
            "applovin.com",
            "applvn.com",
            // Unity Ads
            "unityads.unity3d.com",
            "ads.unity3d.com",
            "unityads.unitychina.cn",
            // ironSource / Supersonic
            "ironsrc.com",
            "supersonicads.com",
            "ssacdn.com",
            // Vungle / Liftoff
            "vungle.com",
            "liftoff.io",
            // Chartboost
            "chartboost.com",
            // AdColony
            "adcolony.com",
            // MoPub
            "mopub.com",
            // InMobi
            "inmobi.com",
            "w.inmobi.com",
            // Smaato
            "smaato.net",
            // Tapjoy
            "tapjoy.com",
            "tapjoyads.com",
            // Pangle / TikTok for Business
            "pangle.io",
            "pangolin-sdk-toutiao.com",
            "pangolin-sdk-toutiao-b.com",
            // Mintegral
            "mintegral.com",
            // Fyber / Digital Turbine
            "fyber.com",
            "inner-active.mobi",
            "digitalturbine.com",
            // Display and video ad exchanges
            "criteo.com",
            "criteo.net",
            "pubmatic.com",
            "rubiconproject.com",
            "openx.net",
            "magnite.com",
            "teads.tv",
            "sharethrough.com",
            "taboola.com",
            "outbrain.com",
            // Mobile ad aggregators
            "ogury.com",
            "loopme.me",
            "startapp.com",
            "startappservice.com",
            "kargo.com",
            "adnxs.com",
            "adsafeprotected.com",
            "fwmrm.net",
            "imrworldwide.com",
            "nielsen.com",
            "adsrvr.org",
            "bidswitch.net",
            "casalemedia.com",
            "smartadserver.com",
            "yieldmo.com",
            "sovrn.com",
            "tremorhub.com",
            "undertone.com",
            "adform.net",
            "improvedigital.com",
            "spotxchange.com",
            "spotx.tv",
            "rhythmone.com",
            "yuMe.com",
            "conversantmedia.com",
            "gumgum.com",
            "districtm.io",
            "sonobi.com",
            "1rx.io",
            "3lift.com",
            "indexww.com",
            "triplelift.com",
            "emxdgt.com",
            "sharethrough.com",
            "teads.tv",
    };

    private static final Set<String> TELEMETRY_SET = immutable(TELEMETRY);
    private static final Set<String> ADS_SET = immutable(APP_ADS);

    private Blocklist() {
    }

    private static Set<String> immutable(String[] values) {
        Set<String> set = new HashSet<String>();
        Collections.addAll(set, values);
        return Collections.unmodifiableSet(set);
    }

    public static Set<String> telemetry() {
        return TELEMETRY_SET;
    }

    public static Set<String> ads() {
        return ADS_SET;
    }

    /** Domains active for the current user choice; this is the set the VPN matches against. */
    public static Set<String> active(boolean blockInAppAds) {
        return active(blockInAppAds, Collections.<String>emptySet());
    }

    /**
     * Same, minus the domains the user explicitly allowed. The per-tracker ticks on the Debloat
     * screen write that allow-list, which is the only blocking control that works on a firmware
     * without package control (Fire OS 5).
     */
    public static Set<String> active(boolean blockInAppAds, Set<String> allowed) {
        Set<String> all = new HashSet<String>(TELEMETRY_SET);
        if (blockInAppAds) {
            all.addAll(ADS_SET);
        }
        if (allowed != null && !allowed.isEmpty()) {
            all.removeAll(allowed);
        }
        return all;
    }

    public static boolean isBlocked(String host, boolean blockInAppAds) {
        if (matches(TELEMETRY_SET, host)) {
            return true;
        }
        return blockInAppAds && matches(ADS_SET, host);
    }

    public static boolean matches(Set<String> blocklist, String host) {
        if (host == null || host.length() == 0) {
            return false;
        }
        String name = host.toLowerCase(Locale.US);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        if (blocklist.contains(name)) {
            return true;
        }
        int dot = name.indexOf('.');
        while (dot >= 0) {
            String suffix = name.substring(dot + 1);
            if (blocklist.contains(suffix)) {
                return true;
            }
            dot = name.indexOf('.', dot + 1);
        }
        return false;
    }

    /** Total entries, both groups. */
    public static int size() {
        return TELEMETRY_SET.size() + ADS_SET.size();
    }

    public static int telemetryCount() {
        return TELEMETRY_SET.size();
    }

    public static int adsCount() {
        return ADS_SET.size();
    }

    /** Entries active for the choice, for the status line. */
    public static int activeCount(boolean blockInAppAds) {
        return telemetryCount() + (blockInAppAds ? adsCount() : 0);
    }

    /** Entries actually blocked, after the per-domain allow-list. */
    public static int activeCount(boolean blockInAppAds, Set<String> allowed) {
        return active(blockInAppAds, allowed).size();
    }
}
