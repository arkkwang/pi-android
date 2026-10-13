package com.example.voiceassist

import org.junit.Assert.*
import org.junit.Test

class SessionNavigationTest {
    private val id = "01a134e7-119b-703f-ba76-c7ee2d9545d0"

    @Test fun coldStartResumeCannotConsumeTargetBeforeCookiesAreReady() {
        val navigation = SessionNavigation()
        val loads = mutableListOf<String>()
        navigation.request(id) // onCreate
        navigation.beginAuthentication() // openFrontend creates WebView, starts asynchronous auth
        repeat(2) { // onResume, including leaving/returning while authentication is in flight
            navigation.takeReadySession()?.let(loads::add)
        }
        assertTrue("No premature page load before cookies", loads.isEmpty())
        assertEquals(id, navigation.pendingSession)
        navigation.authenticationSucceeded() // showAuthenticatedPage: all cookies installed
        loads.add(navigation.takeReadySession() ?: "home")
        assertEquals("Initial load must target the session, not overwrite it with home", listOf(id), loads)
        assertNull(navigation.takeReadySession()) // following onResume must not repeat navigation
    }

    @Test fun warmStartConsumesNewIntentOnce() {
        val navigation = SessionNavigation()
        navigation.authenticationSucceeded()
        navigation.request(id)
        assertEquals(id, navigation.takeReadySession())
        assertNull(navigation.takeReadySession())
    }

    @Test fun authenticationCompletingBeforeResumeStillLoadsTargetOnce() {
        val navigation = SessionNavigation()
        navigation.request(id)
        navigation.beginAuthentication()
        navigation.authenticationSucceeded()
        assertEquals(id, navigation.takeReadySession())
        assertNull(navigation.takeReadySession())
    }

    @Test fun intentArrivingDuringAuthenticationUsesLatestTarget() {
        val navigation = SessionNavigation()
        navigation.request("older-session")
        navigation.beginAuthentication()
        navigation.request(id)
        assertNull(navigation.takeReadySession())
        navigation.authenticationSucceeded()
        assertEquals(id, navigation.takeReadySession())
    }

    @Test fun failedAuthenticationAndRetryRetainTarget() {
        val navigation = SessionNavigation()
        navigation.request(id)
        navigation.beginAuthentication()
        assertNull(navigation.takeReadySession()) // failure never enables navigation
        navigation.beginAuthentication() // explicit retry
        assertNull(navigation.takeReadySession())
        navigation.authenticationSucceeded()
        assertEquals(id, navigation.takeReadySession())
    }

    @Test fun rebuildingFrontendResetsReadiness() {
        val navigation = SessionNavigation()
        navigation.authenticationSucceeded()
        navigation.request(id)
        navigation.beginAuthentication()
        assertNull(navigation.takeReadySession())
        navigation.authenticationSucceeded()
        assertEquals(id, navigation.takeReadySession())
    }

    @Test fun profileSwitchCannotNavigateToAnotherProfilesSession() {
        val navigation = SessionNavigation()
        navigation.request(id, "profile-a")
        navigation.beginAuthentication()
        navigation.authenticationSucceeded()
        assertNull(navigation.takeReadySession("profile-b"))
        assertNull("Discard mismatched target rather than replaying later", navigation.takeReadySession("profile-a"))
        navigation.request(id, "profile-a")
        assertEquals(id, navigation.takeReadySession("profile-a"))
    }

    @Test fun ordinaryLaunchHasNoTarget() {
        val navigation = SessionNavigation()
        navigation.request(null)
        navigation.beginAuthentication()
        navigation.authenticationSucceeded()
        assertNull(navigation.takeReadySession())
    }

    @Test fun invalidOrAbsentIntentDoesNotReplacePendingTarget() {
        val navigation = SessionNavigation()
        navigation.request(id)
        listOf(null, "", "../bad", "a&cwd=x", "x".repeat(129)).forEach(navigation::request)
        assertEquals(id, navigation.pendingSession)
        navigation.authenticationSucceeded()
        assertEquals(id, navigation.takeReadySession())
    }
}
