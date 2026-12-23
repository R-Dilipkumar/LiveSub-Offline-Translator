package com.example

import android.os.Build
import org.junit.Assume.assumeTrue
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Skips a test on real phones: these tests change settings and delete history. (Running them
 * through Gradle also uninstalls the app afterwards, with its models. Use an emulator.)
 */
class EmulatorOnly : TestRule {
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            assumeTrue("Only on an emulator", Build.HARDWARE in setOf("ranchu", "goldfish"))
            base.evaluate()
        }
    }
}
