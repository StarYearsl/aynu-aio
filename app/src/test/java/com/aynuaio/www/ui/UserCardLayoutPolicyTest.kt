package com.aynuaio.www.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserCardLayoutPolicyTest {
    @Test
    fun `profile page has three default account cards`() {
        assertEquals(
            listOf(UserCardType.ACCOUNT, UserCardType.UJING_ACCOUNT, UserCardType.ACADEMIC),
            UserCardLayoutPolicy.profileDefaults
        )
    }

    @Test
    fun `new layouts group switches and keep action cards outside`() {
        val result = UserCardLayoutPolicy.restorePages("", "", "", null)
        assertEquals(
            listOf(
                UserCardType.FEATURE_MANAGEMENT,
                UserCardType.LOG,
                UserCardType.UPDATE
            ),
            result.settings
        )
        assertEquals(
            listOf(UserCardType.ELECTRICITY),
            result.features
        )
    }

    @Test
    fun `moving a profile card appends it to settings without duplication`() {
        val defaults = UserCardLayoutPolicy.restorePages("", "", "", null)
        val result = UserCardLayoutPolicy.moveToSettings(UserCardType.ACCOUNT, defaults)

        assertEquals(listOf(UserCardType.UJING_ACCOUNT, UserCardType.ACADEMIC), result.profile)
        assertEquals(UserCardLayoutPolicy.settingsDefaults + UserCardType.ACCOUNT, result.settings)
        assertEquals(defaults.features, result.features)
    }

    @Test
    fun `moving a card out then to profile before restart keeps it out of group`() {
        val defaults = UserCardLayoutPolicy.restorePages("", "", "", null)
        val movedOut = UserCardLayoutPolicy.moveToSettings(UserCardType.ELECTRICITY, defaults)
        assertEquals(UserCardLayoutPolicy.settingsDefaults + UserCardType.ELECTRICITY, movedOut.settings)
        val result = UserCardLayoutPolicy.moveToProfile(UserCardType.ELECTRICITY, movedOut)
        assertEquals(UserCardLayoutPolicy.profileDefaults + UserCardType.ELECTRICITY, result.profile)
        assertEquals(UserCardLayoutPolicy.settingsDefaults, result.settings)
        assertEquals(defaults.features - UserCardType.ELECTRICITY, result.features)
        assertEquals(result, reload(result))
    }

    @Test
    fun `old layout ignores removed cards while preserving overrides and grouping features`() {
        val result = UserCardLayoutPolicy.restorePages(
            profileSaved = "USE_CODE,LOG,UJING_ACCOUNT",
            settingsSaved = "ABOUT,NOTIFY,TREND,UPDATE,ACCOUNT,PLUGIN_MANAGEMENT",
            legacySaved = "",
            featureSaved = null
        )

        assertEquals(listOf(UserCardType.LOG, UserCardType.UJING_ACCOUNT, UserCardType.ACADEMIC), result.profile)
        assertEquals(
            listOf(
                UserCardType.FEATURE_MANAGEMENT,
                UserCardType.UPDATE,
                UserCardType.ACCOUNT
            ),
            result.settings
        )
        assertEquals(UserCardLayoutPolicy.featureDefaults, result.features)
    }

    @Test
    fun `legacy single page order is partitioned while ignoring removed cards`() {
        val result = UserCardLayoutPolicy.restorePages(
            profileSaved = "",
            settingsSaved = "",
            legacySaved = "LOG,ACCOUNT,TREND,USE_CODE,UPDATE,ABOUT",
            featureSaved = null
        )

        assertEquals(
            listOf(UserCardType.ACCOUNT, UserCardType.UJING_ACCOUNT, UserCardType.ACADEMIC),
            result.profile
        )
        assertEquals(
            listOf(
                UserCardType.LOG,
                UserCardType.FEATURE_MANAGEMENT,
                UserCardType.UPDATE
            ),
            result.settings
        )
        assertEquals(UserCardLayoutPolicy.featureDefaults, result.features)
    }

    @Test
    fun `saved feature order extracts old action cards directly below the switch group`() {
        val result = UserCardLayoutPolicy.restorePages(
            profileSaved = "ACCOUNT,UJING_ACCOUNT",
            settingsSaved = "ABOUT,FEATURE_MANAGEMENT,UPDATE",
            legacySaved = "",
            featureSaved = "TREND,LOG,NOTIFY"
        )
        assertEquals(
            listOf(
                UserCardType.FEATURE_MANAGEMENT,
                UserCardType.LOG,
                UserCardType.UPDATE
            ),
            result.settings
        )
        assertEquals(listOf(UserCardType.ELECTRICITY), result.features)
        assertEquals(result, reload(result))
    }

    @Test
    fun `empty group survives reload and moved feature is only shown once`() {
        val defaults = UserCardLayoutPolicy.restorePages("", "", "", null)
        val emptyGroup = defaults.features.fold(defaults) { pages, type ->
            UserCardLayoutPolicy.moveToSettings(type, pages)
        }
        assertEquals(emptyGroup, reload(emptyGroup))
        assertTrue(emptyGroup.features.isEmpty())

        assertEquals(emptyGroup, UserCardLayoutPolicy.moveToFeatures(UserCardType.LOG, emptyGroup))

        val regrouped = UserCardLayoutPolicy.moveToFeatures(UserCardType.ELECTRICITY, emptyGroup)
        assertEquals(listOf(UserCardType.ELECTRICITY), regrouped.features)
        assertEquals(emptyGroup.settings - UserCardType.ELECTRICITY, regrouped.settings)
        assertEquals(regrouped, reload(regrouped))
    }

    @Test
    fun `swapCards swaps two cards in place`() {
        val original = listOf(UserCardType.UJING_ACCOUNT, UserCardType.LOG, UserCardType.ACCOUNT)
        val edited = UserCardLayoutPolicy.swapCards(original, UserCardType.ACCOUNT, UserCardType.UJING_ACCOUNT)
        assertEquals(listOf(UserCardType.ACCOUNT, UserCardType.LOG, UserCardType.UJING_ACCOUNT), edited)
    }

    private fun reload(pages: UserCardLayoutPolicy.CardPages) = UserCardLayoutPolicy.restorePages(
        profileSaved = pages.profile.joinToString(",") { it.name },
        settingsSaved = pages.settings.joinToString(",") { it.name },
        legacySaved = "",
        featureSaved = pages.features.joinToString(",") { it.name }
    )
}
