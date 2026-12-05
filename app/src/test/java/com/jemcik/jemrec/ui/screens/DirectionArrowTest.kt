package com.jemcik.jemrec.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.ui.DirectionArrow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/**
 * The call's direction arrow left to right and right to left: out up-right
 * and in down-left, and right to left their mirror images, out up-left and
 * in down-right (DirectionArrow, 1.14).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class DirectionArrowTest : ScreenTest() {

    @Composable
    private fun Arrows(label: String) =
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label)
            Text("out")
            DirectionArrow(incoming = false)
            Text("in")
            DirectionArrow(incoming = true)
        }

    @Test fun leftToRightAndRightToLeft() {
        show {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Arrows("LTR")
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Arrows("RTL") }
            }
        }
        snap("direction-arrows")
    }
}
