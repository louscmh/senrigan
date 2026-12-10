package io.github.louscmh.senrigan.ocr.lens

import io.github.louscmh.senrigan.ocr.Fixtures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * Uploads fixtures/synthetic-horizontal/screenshot.png (a rendered stand-in, never a game
 * capture) to Google Lens and checks the text matches the saved fixture. Opt-in, since it needs
 * the network and sends the image to Google:
 *
 *     SENRIGAN_LENS_LIVE=1 ./gradlew :ocr:test --tests '*LensClientLiveTest*'
 */
@EnabledIfEnvironmentVariable(named = "SENRIGAN_LENS_LIVE", matches = "1")
class LensClientLiveTest {
    @Test
    fun `live Lens reads the synthetic fixture like the saved response`() {
        val name = "synthetic-horizontal"
        val png = ImageIO.read(Fixtures.file(name, "screenshot.png"))
        val (w, h) = LensClient.uploadSize(png.width, png.height)
        val scaled = if (w == png.width && h == png.height) png else BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also {
            it.createGraphics().drawImage(png.getScaledInstance(w, h, java.awt.Image.SCALE_SMOOTH), 0, 0, null)
        }
        val rgb = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().drawImage(scaled, 0, 0, null) }
        val jpeg = ByteArrayOutputStream().also { out ->
            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            val param = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = LensClient.JPEG_QUALITY / 100f
            }
            ImageIO.createImageOutputStream(out).use { ios ->
                writer.output = ios
                writer.write(null, IIOImage(rgb, null, null), param)
            }
        }.toByteArray()

        val result = LensClient(timeoutMillis = 15_000).recognize(EncodedImage(jpeg, w, h), png.width, png.height)
        val live = LensNormalizer.normalize(result.layout)
        val saved = Fixtures.ocr(name)
        assertEquals(saved.blocks.map { it.text }, live.blocks.map { it.text })
    }
}
