package com.example.mt5aiagent

import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityInstrumentedTest {

    @Test
    fun testMainActivityLaunchesAndShowsDashboard() {
        // 1. Buka MainActivity
        val scenario = ActivityScenario.launch(MainActivity::class.java)

        // 2. Verifikasi beberapa elemen UI utama ada di layar
        onView(withId(R.id.tvAiStatus))
            .check(matches(isDisplayed()))

        onView(withId(R.id.btnToggleService))
            .check(matches(isDisplayed()))
            .check(matches(withText("Mulai Otonom 24/7 (V11.6)")))

        onView(withId(R.id.tvDashWR))
            .check(matches(isDisplayed()))

        onView(withId(R.id.etCommandInput))
            .check(matches(isDisplayed()))

        // 3. Tutup Activity
        scenario.close()
    }
}