package io.github.louscmh.senrigan.ocr

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

class BlackScreenTest {
    companion object {
        // The system bars drawn into the synthetic-black* fixtures (prototype/make_synthetic.py).
        const val STATUS_BAR = 100
        const val NAV_BAR = 56

        @JvmStatic
        fun fixtures() = Fixtures.names
    }

    private fun image(name: String): BufferedImage = ImageIO.read(Fixtures.file(name, "screenshot.png"))

    private fun isBlack(img: BufferedImage, top: Int = STATUS_BAR, bottom: Int = NAV_BAR) =
        BlackScreen.isBlack(img.width, img.height, top = top, bottom = bottom) { y, row ->
            img.getRGB(0, y, img.width, 1, row, 0, img.width)
        }

    @Test
    fun `protected content is black apart from the system bars`() {
        assertTrue(isBlack(image("synthetic-black")))
    }

    @Test
    fun `a real Incognito capture is black, despite the Edge panel handle at the right edge`() {
        // Captured on the owner's phone (3-button navigation): status bar 94 px, navigation bar 135 px.
        assertTrue(isBlack(image("protected-incognito"), top = 94, bottom = 135))
    }

    @Test
    fun `the system bars count when they aren't left out`() {
        assertFalse(isBlack(image("synthetic-black"), top = 0, bottom = 0))
    }

    @Test
    fun `a dark scene with one short line of text still goes to OCR`() {
        assertFalse(isBlack(image("synthetic-black-text")))
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    fun `screens with text are not black`(name: String) {
        assertFalse(isBlack(image(name)), name)
    }

    @Test
    fun `a few stray pixels are allowed`() {
        val img = BufferedImage(1080, 2316, BufferedImage.TYPE_INT_RGB)
        for (i in 0 until 5) img.setRGB(400 + i * 40, 1200, 0xFFFFFF)
        assertTrue(isBlack(img))
    }

    @Test
    fun `text next to the edge band still counts`() {
        val img = BufferedImage(1080, 2316, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(40, 1100, 200, 40) // a short line of text, just inside the edge band
        g.dispose()
        assertFalse(isBlack(img))
    }

    @Test
    fun `nothing left after the bars is not black`() {
        val img = BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB)
        assertFalse(isBlack(img, top = 60, bottom = 60))
    }
}
