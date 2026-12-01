package neth.iecal.curbox.ui.activity

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import neth.iecal.curbox.R
import neth.iecal.curbox.guardian.ui.GuardianCalibrationFragment
import neth.iecal.curbox.guardian.ui.GuardianDashboardFragment
import neth.iecal.curbox.guardian.ui.GuardianFocusFragment
import neth.iecal.curbox.guardian.ui.GuardianPolicyFragment
import neth.iecal.curbox.guardian.ui.GuardianSettingsFragment
import neth.iecal.curbox.ui.fragments.installation.AccessibilityGuide
import neth.iecal.curbox.ui.fragments.installation.onboarding.OnboardingFragment
import neth.iecal.curbox.ui.fragments.main.focus.FocusFragment
import neth.iecal.curbox.ui.fragments.main.reducers.ReducersFragment
import neth.iecal.curbox.ui.fragments.main.reducers.analytics.AdvancedAnalyticsFragment
import neth.iecal.curbox.ui.fragments.main.reducers.analytics.IntentsLogFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.grayscale.CreateGrayscaleGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.grayscale.GrayscaleFragment
import neth.iecal.curbox.ui.fragments.main.usage.AllAppsUsageFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker.AppBlockerGroupsFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker.CreateAppGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.autodnd.AutoDndFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.autodnd.CreateAutoDndGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.reelBlocker.ReelBlockerFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.keywordBlocker.KeywordBlockerFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.keywordBlocker.CreateKeywordGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.uiHider.UiHiderFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.uiHider.UiHiderEditorFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.AntiUninstallFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.ServiceProtectionFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.SettingsChangeDelayFragment
import androidx.core.view.isVisible
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import neth.iecal.curbox.utils.BlurFadeAnimator
import neth.iecal.curbox.utils.ExtensionPromo

class FragmentActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        val sharedPreferences = getSharedPreferences("AppPreferences", android.content.Context.MODE_PRIVATE)
        if (!sharedPreferences.getBoolean("isFirstLaunchComplete", false)) {
            sharedPreferences.edit()
                .putBoolean("hasAcceptedTerms", true)
                .putBoolean("isFirstLaunchComplete", true)
                .apply()
        }
        val selectedFragment = intent.getStringExtra("fragment") ?: GuardianDashboardFragment.FRAGMENT_ID

        super.onCreate(savedInstanceState)

        // Screens for features this flavor does not ship stay unreachable even
        // through shortcuts or external intents.
        val strippedFromFlavor =
            (!neth.iecal.curbox.BuildConfig.SUPPORTS_UI_HIDER &&
                (selectedFragment == UiHiderFragment.FRAGMENT_ID || selectedFragment == UiHiderEditorFragment.FRAGMENT_ID)) ||
            (!neth.iecal.curbox.BuildConfig.SUPPORTS_ANTI_UNINSTALL &&
                selectedFragment == AntiUninstallFragment.FRAGMENT_ID)
        if (strippedFromFlavor) {
            finish()
            return
        }

        enableEdgeToEdge()
        setContentView(R.layout.activity_fragment)

        val bottomNav = findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottom_nav)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = ime.bottom > 0
            val allowBottomNav = bottomNav.tag as? Boolean == true

            if (allowBottomNav) {
                bottomNav.isVisible = !imeVisible
            }

            // If bottom navigation is visible, it handles the bottom system bar inset itself.
            // We only apply the bottom padding from system bars or IME if bottom nav is hidden.
            val bottomPadding = if (bottomNav.isVisible) {
                0
            } else {
                maxOf(systemBars.bottom, ime.bottom)
            }

            v.setPadding(systemBars.left, systemBars.top, systemBars.right, bottomPadding)
            insets
        }

        when (selectedFragment) {
            OnboardingFragment.FRAGMENT_ID,
            AccessibilityGuide.FRAGMENT_ID,
            AllAppsUsageFragment.FRAGMENT_ID,
            AppBlockerGroupsFragment.FRAGMENT_ID,
            CreateAppGroupFragment.FRAGMENT_ID,
            ReelBlockerFragment.FRAGMENT_ID,
            AutoDndFragment.FRAGMENT_ID,
            CreateAutoDndGroupFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment.FRAGMENT_ID,
            GrayscaleFragment.FRAGMENT_ID,
            CreateGrayscaleGroupFragment.FRAGMENT_ID,
                UiHiderFragment.FRAGMENT_ID,
                UiHiderEditorFragment.FRAGMENT_ID,
                IntentsLogFragment.FRAGMENT_ID,
                AdvancedAnalyticsFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages.MindfulMessagesFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.sip_stretch.SipStretchFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.scheduled_notifications.ScheduledNotificationsFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.urge_surf.UrgeSurfFragment.FRAGMENT_ID,
            KeywordBlockerFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.api.ApiFragment.FRAGMENT_ID,
            AntiUninstallFragment.FRAGMENT_ID,
            ServiceProtectionFragment.FRAGMENT_ID,
            SettingsChangeDelayFragment.FRAGMENT_ID,
            GuardianCalibrationFragment.FRAGMENT_ID,
            CreateKeywordGroupFragment.FRAGMENT_ID -> {
                // Hide bottom nav for these standalone fragments
                bottomNav.visibility = android.view.View.GONE
                
                val fragment = when (selectedFragment) {
                    OnboardingFragment.FRAGMENT_ID -> OnboardingFragment()
                    AllAppsUsageFragment.FRAGMENT_ID -> AllAppsUsageFragment()
                    AppBlockerGroupsFragment.FRAGMENT_ID -> AppBlockerGroupsFragment()
                    CreateAppGroupFragment.FRAGMENT_ID -> CreateAppGroupFragment()
                    ReelBlockerFragment.FRAGMENT_ID -> ReelBlockerFragment()
                    KeywordBlockerFragment.FRAGMENT_ID -> KeywordBlockerFragment()
                    CreateKeywordGroupFragment.FRAGMENT_ID -> CreateKeywordGroupFragment()
                    UiHiderFragment.FRAGMENT_ID -> UiHiderFragment()
                    UiHiderEditorFragment.FRAGMENT_ID -> UiHiderEditorFragment()
                    AutoDndFragment.FRAGMENT_ID -> AutoDndFragment()
                    CreateAutoDndGroupFragment.FRAGMENT_ID -> CreateAutoDndGroupFragment()
                    neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment.FRAGMENT_ID -> neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment()
                    GrayscaleFragment.FRAGMENT_ID -> GrayscaleFragment()
                    CreateGrayscaleGroupFragment.FRAGMENT_ID -> CreateGrayscaleGroupFragment()
                    neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages.MindfulMessagesFragment.FRAGMENT_ID -> neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages.MindfulMessagesFragment()
                    neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.sip_stretch.SipStretchFragment.FRAGMENT_ID -> neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.sip_stretch.SipStretchFragment()
                    neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.scheduled_notifications.ScheduledNotificationsFragment.FRAGMENT_ID -> neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.scheduled_notifications.ScheduledNotificationsFragment()
                    neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.urge_surf.UrgeSurfFragment.FRAGMENT_ID -> neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.urge_surf.UrgeSurfFragment()
                    IntentsLogFragment.FRAGMENT_ID -> IntentsLogFragment()
                    AdvancedAnalyticsFragment.FRAGMENT_ID -> AdvancedAnalyticsFragment()
                    neth.iecal.curbox.ui.fragments.main.reducers.api.ApiFragment.FRAGMENT_ID -> neth.iecal.curbox.ui.fragments.main.reducers.api.ApiFragment()
                    // Sync removed
                    AntiUninstallFragment.FRAGMENT_ID -> AntiUninstallFragment()
                    ServiceProtectionFragment.FRAGMENT_ID -> ServiceProtectionFragment()
                    SettingsChangeDelayFragment.FRAGMENT_ID -> SettingsChangeDelayFragment()
                    GuardianCalibrationFragment.FRAGMENT_ID -> GuardianCalibrationFragment()
                    else -> AccessibilityGuide()
                }
                fragment.arguments = intent.extras

                supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_holder, fragment)
                    .commit()
            }
            else -> {
                // Show bottom nav for main fragments
                bottomNav.tag = true
                bottomNav.visibility = android.view.View.VISIBLE

                if (savedInstanceState == null) {
                    bottomNav.selectedItemId = R.id.nav_usage
                    showTab(R.id.nav_usage, commitNow = true)
                }

                bottomNav.setOnItemSelectedListener { item ->
                    if (item.itemId == bottomNav.selectedItemId) return@setOnItemSelectedListener false

                    switchTab(item.itemId)
                    true
                }
            }
        }
    }

    private fun maybeShowTermsConsent() {
        val prefs = getSharedPreferences("AppPreferences", Context.MODE_PRIVATE)
        if (prefs.getBoolean("hasAcceptedTerms", false)) return

        val view = layoutInflater.inflate(R.layout.dialog_terms_consent, null)
        view.findViewById<TextView>(R.id.terms_link).setOnClickListener {
            openUrl(getString(R.string.terms_url))
        }
        view.findViewById<TextView>(R.id.privacy_link).setOnClickListener {
            openUrl(getString(R.string.privacy_url))
        }

        MaterialAlertDialogBuilder(this)
            .setView(view)
            .setCancelable(false)
            .setPositiveButton(R.string.terms_consent_agree) { _, _ ->
                prefs.edit().putBoolean("hasAcceptedTerms", true).apply()
            }
            .setNegativeButton(R.string.terms_consent_exit) { _, _ ->
                finishAffinity()
            }
            .show()
    }

    // The changelog shown here is the same file fastlane ships to the stores,
    // copied into assets/changelogs/<versionCode>.txt at build time.
    // Returns true when the dialog was shown.
    private fun maybeShowWhatsNew(): Boolean {
        val prefs = getSharedPreferences("AppPreferences", Context.MODE_PRIVATE)

        // A user who has not agreed to the terms yet is looking at that dialog.
        // Leave the version unrecorded so the changelog shows on the next launch.
        if (!prefs.getBoolean("hasAcceptedTerms", false)) return false

        val currentVersion = neth.iecal.curbox.BuildConfig.VERSION_CODE
        if (prefs.getInt("lastSeenVersionCode", 0) == currentVersion) return false
        prefs.edit().putInt("lastSeenVersionCode", currentVersion).apply()

        // Someone still in onboarding just installed the app, so nothing is new to them.
        if (!prefs.getBoolean("isFirstLaunchComplete", false)) return false

        val changelog = try {
            assets.open("changelogs/$currentVersion.txt").bufferedReader().use { it.readText() }.trim()
        } catch (e: Exception) {
            return false
        }
        if (changelog.isEmpty()) return false

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.whats_new_title)
            .setMessage(changelog)
            .setPositiveButton(R.string.whats_new_dismiss, null)
            .setOnDismissListener { if (!isFinishing) ExtensionPromo.maybeShow(this) }
            .show()
        return true
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // Tags used to keep each bottom nav tab's fragment (and its ViewModel/cached
    // data) alive across switches, instead of recreating it every time. Recreating
    // used to force a full reload (and its loading flash) on every tab revisit.
    private val tabTags = mapOf(
        R.id.nav_usage to "tab_usage",
        R.id.nav_focus to "tab_focus",
        R.id.nav_reducers to "tab_reducers",
        R.id.nav_info to "tab_info",
    )

    private fun createTabFragment(itemId: Int): Fragment = when (itemId) {
        R.id.nav_usage -> GuardianDashboardFragment()
        R.id.nav_focus -> GuardianFocusFragment()
        R.id.nav_reducers -> GuardianPolicyFragment()
        R.id.nav_info -> GuardianSettingsFragment()
        else -> GuardianDashboardFragment()
    }

    private fun showTab(itemId: Int, commitNow: Boolean = false) {
        val tag = tabTags[itemId] ?: return
        val fm = supportFragmentManager

          fm.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)

        val transaction = fm.beginTransaction()

        for ((id, otherTag) in tabTags) {
            if (id != itemId) {
                fm.findFragmentByTag(otherTag)?.let { transaction.hide(it) }
            }
        }

        val target = fm.findFragmentByTag(tag)
        if (target == null) {
            transaction.add(R.id.fragment_holder, createTabFragment(itemId), tag)
        } else {
            transaction.show(target)
        }

        if (commitNow) transaction.commitNow() else transaction.commit()
    }

    private fun switchTab(itemId: Int) {
        val container = findViewById<android.view.View>(R.id.fragment_holder)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BlurFadeAnimator.fadeOut(container) {
                showTab(itemId, commitNow = true)
                BlurFadeAnimator.fadeIn(container)
            }
        } else {
            showTab(itemId)
        }
    }
}
