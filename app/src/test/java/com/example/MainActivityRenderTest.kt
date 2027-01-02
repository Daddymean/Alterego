package com.example

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.lifecycle.ViewModelProvider
import com.example.ui.PersonaViewModel
import com.example.ui.JournalAnalysisViewModel
import com.example.ui.theme.MyApplicationTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class MainActivityStartupTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    /** Local Vault Profile keeps the separate offline Grim/journal screens reachable from Settings. */
    private fun openSettingsInLocalVaultProfile() {
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Settings & Vault").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_vault_list")
            .performScrollToNode(hasTestTag("local_vault_profile_card"))
        composeTestRule.onNodeWithTag("local_vault_profile_status").assertIsDisplayed()
    }

    @Test
    fun grimOpensWithoutFirebaseAndReturnsWithoutOpeningCloud() {
        openSettingsInLocalVaultProfile()
        composeTestRule.onNodeWithTag("open_offline_grim").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("offline_grim_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("offline_grim_exit").performClick()
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertIsDisplayed()
    }

    @Test
    fun journalExitProtectsTheDraft() {
        openSettingsInLocalVaultProfile()
        composeTestRule.onNodeWithTag("open_offline_journal").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("offline_journal_body").performScrollTo().performTextInput("Unsaved")
        composeTestRule.onNodeWithTag("offline_journal_exit").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Keep writing").performClick()
        composeTestRule.onNodeWithTag("offline_journal_body").performScrollTo().assertTextContains("Unsaved")
        composeTestRule.onNodeWithTag("offline_journal_exit").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Discard and leave").performClick()
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertIsDisplayed()
    }

    @Test
    fun offlineDraftSurvivesActivityRecreation() {
        openSettingsInLocalVaultProfile()
        composeTestRule.onNodeWithTag("open_offline_journal").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("offline_journal_title").performScrollTo().performTextInput("Synthetic title")
        composeTestRule.onNodeWithTag("offline_journal_body").performScrollTo().performTextInput("Synthetic draft")
        composeTestRule.activityRule.scenario.recreate()
        composeTestRule.onNodeWithTag("offline_journal_title").performScrollTo().assertTextContains("Synthetic title")
        composeTestRule.onNodeWithTag("offline_journal_body").performScrollTo().assertTextContains("Synthetic draft")
    }

    @Test
    fun missingFirebaseConfigurationOpensLocalVaultProfileWithoutCloud() {
        // No google-services config in the test build: the full app opens on local storage.
        composeTestRule.onNodeWithTag("firebase_configuration_missing").assertDoesNotExist()
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertIsDisplayed()
        openSettingsInLocalVaultProfile()
        composeTestRule.onNodeWithTag("enable_cloud_sync").assertDoesNotExist()
        composeTestRule.onNodeWithTag("open_offline_journal").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("offline_journal_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("offline_journal_exit").performClick()
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class MainActivityRenderTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun verifyMainActivityRendersAllPrimaryTabs() {
        // Exercise the authenticated UI directly, without real Firebase credentials.
        val activity = composeTestRule.activity
        val persona = ViewModelProvider(activity, PersonaViewModel.Factory)[PersonaViewModel::class.java]
        val analysis = ViewModelProvider(activity, JournalAnalysisViewModel.Factory)[JournalAnalysisViewModel::class.java]
        composeTestRule.setContent {
            MyApplicationTheme {
                MirrorPersonaApp(viewModel = persona, journalAnalysisViewModel = analysis)
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Mirror Persona", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("dashboard_active_persona_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("hub_action_journal").assertIsDisplayed()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_dashboard.png")

        composeTestRule.onNodeWithTag("nav_journal").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("daily_mood_tracker_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("daily_journal_composer_card").assertIsDisplayed()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_journal.png")
        composeTestRule.onNodeWithTag("daily_journal_content_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_submit_daily_journal").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("add_journal_fab").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_chat").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_input_field").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_memory_context_bar").assertIsDisplayed()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_chat.png")

        composeTestRule.onNodeWithTag("nav_personas").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("studio_preview_stage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customizer_tab_appearance").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customizer_tab_voice").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customizer_tab_personality").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customizer_tab_memory").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_save_companion").assertIsDisplayed()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_studio.png")

        composeTestRule.onNodeWithTag("customizer_tab_voice").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("voice_engine_gemini").assertIsDisplayed()
        composeTestRule.onNodeWithTag("voice_engine_system").assertIsDisplayed()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_studio_voice.png")

        composeTestRule.onNodeWithTag("customizer_tab_memory").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("memory_digest_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_synthesize_memory").assertIsDisplayed()
        composeTestRule.onNodeWithTag("memory_search_input").assertIsDisplayed()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_studio_memory.png")

        composeTestRule.onNodeWithTag("nav_arena").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("arena_tab_0").assertIsDisplayed()

        composeTestRule.onNodeWithTag("topbar_vault_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_vault_list")
            .performScrollToNode(hasTestTag("phone_learning_card"))
        composeTestRule.onNodeWithTag("phone_learning_card").assertIsDisplayed()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_vault.png")

        composeTestRule.onNodeWithTag("topbar_back_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("topbar_sentiment_dashboard_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sentiment_dashboard_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sentiment_kpi_grid").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_empty_load_demo_moods").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sentiment_demo_preview_banner").assertExists()
        composeTestRule.onNodeWithTag("sentiment_trajectory_chart_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_dashboard_spar_patterns").assertDoesNotExist()
        composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/main_sentiment_dashboard.png")
        composeTestRule.onNodeWithTag("btn_empty_load_demo_moods").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sentiment_demo_preview_banner").assertDoesNotExist()
    }
}
