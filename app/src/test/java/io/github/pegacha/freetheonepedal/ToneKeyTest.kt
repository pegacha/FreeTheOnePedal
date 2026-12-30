package io.github.pegacha.freetheonepedal

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import io.github.pegacha.freetheonepedal.appearance.Appearance
import io.github.pegacha.freetheonepedal.appearance.ThemeMode
import io.github.pegacha.freetheonepedal.ui.BrowseScreen
import io.github.pegacha.freetheonepedal.ui.MainViewModel
import io.github.pegacha.freetheonepedal.ui.theme.AppTheme
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app comes without a TONE3000 key: each user gives it their own. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class ToneKeyTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `asks for a key and remembers it`() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        // As left behind by a version that came with a key.
        application.getSharedPreferences("nam", Context.MODE_PRIVATE).edit().putString("access", "old").commit()
        val viewModel = MainViewModel(application)
        assertFalse(viewModel.hasToneKey.value || viewModel.signedIn.value)
        compose.setContent { AppTheme(Appearance(themeMode = ThemeMode.DARK)) { Surface { BrowseScreen(viewModel, SnackbarHostState()) {} } } }
        compose.onNodeWithText("Open TONE3000").assertIsEnabled()
        val field = compose.onNode(hasSetTextAction())
        val button = compose.onNodeWithText("Sign in")
        button.assertIsNotEnabled()
        field.performTextReplacement("t3k_cs_abc")
        compose.onNodeWithText("That's the secret key. Keep it to yourself.").assertExists()
        button.assertIsNotEnabled()
        field.performTextReplacement("  t3k_pub_abc ")
        button.assertIsEnabled()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens/50-key.png").apply { parentFile!!.mkdirs() }.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }

        viewModel.setToneKey("t3k_pub_abc")
        compose.onNodeWithText("Change key").assertExists()
        assertTrue(MainViewModel(application).hasToneKey.value)
        viewModel.forgetToneKey()
        compose.onNodeWithText("Open TONE3000").assertExists()
        assertFalse(MainViewModel(application).hasToneKey.value)
    }
}
