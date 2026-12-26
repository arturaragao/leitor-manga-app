package eu.kanade.tachiyomi.ui.reader.loader

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipFile

class DownloadPageLoaderZipTest {

    @Test
    fun `le todas as imagens de cbz stored com data descriptor`(@TempDir tempDir: File) {
        val jpeg1 = byteArrayOf(
            0xFF.toByte(),
            0xD8.toByte(),
            0xFF.toByte(),
            0xE0.toByte(),
            0x00,
            0x10,
            0x4A,
            0x46,
            0x49,
            0x46,
            0x00,
            0x01,
            0x01,
        )
        val jpeg2 = byteArrayOf(
            0xFF.toByte(),
            0xD8.toByte(),
            0xFF.toByte(),
            0xE0.toByte(),
            0x00,
            0x10,
            0x4A,
            0x46,
            0x49,
            0x46,
            0x00,
            0x01,
            0x02,
            0x03,
        )
        val xml = "<ComicInfo/>".toByteArray(Charsets.UTF_8)

        val cbz = File(tempDir, "chapter.cbz")
        cbz.writeBytes(
            criarZipStoredComDataDescriptor(
                listOf(
                    "002.jpg" to jpeg2,
                    "ComicInfo.xml" to xml,
                    "001.jpg" to jpeg1,
                ),
            ),
        )

        ZipFile(cbz).use { zf ->
            val entradas = listarEntradasImagemZip(zf) { entry, zip ->
                val header = ByteArray(3)
                val lidos = zip.getInputStream(entry).use { it.read(header) }
                entry.name.endsWith(".jpg", ignoreCase = true) &&
                    lidos == 3 &&
                    header.contentEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            }
            entradas shouldHaveSize 2
            entradas[0].name shouldBe "001.jpg"
            entradas[1].name shouldBe "002.jpg"
            entradas[0].size.toInt() shouldBeGreaterThan 0
            entradas[1].size.toInt() shouldBeGreaterThan 0
            zf.getInputStream(entradas[0]).use { it.readBytes() } shouldBe jpeg1
            zf.getInputStream(entradas[1]).use { it.readBytes() } shouldBe jpeg2
        }
    }

    private fun criarZipStoredComDataDescriptor(itens: List<Pair<String, ByteArray>>): ByteArray {
        val body = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()

        fun writeLe16(out: ByteArrayOutputStream, value: Int) {
            out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array())
        }

        fun writeLe32(out: ByteArrayOutputStream, value: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
        }

        for ((nome, dados) in itens) {
            val nomeBytes = nome.toByteArray(Charsets.UTF_8)
            val offset = body.size()
            val crc = CRC32().apply { update(dados) }.value.toInt()

            // Local file header: STORED (0) + bit flag 0x0008 (data descriptor), crc/csize/usize zerados
            writeLe32(body, 0x04034B50)
            writeLe16(body, 20)
            writeLe16(body, 0x0008)
            writeLe16(body, 0)
            writeLe16(body, 0)
            writeLe16(body, 0)
            writeLe32(body, 0)
            writeLe32(body, 0)
            writeLe32(body, 0)
            writeLe16(body, nomeBytes.size)
            writeLe16(body, 0)
            body.write(nomeBytes)

            // Dados brutos
            body.write(dados)

            // Data descriptor
            writeLe32(body, 0x08074B50)
            writeLe32(body, crc)
            writeLe32(body, dados.size)
            writeLe32(body, dados.size)

            // Central directory header com tamanhos reais
            writeLe32(central, 0x02014B50)
            writeLe16(central, 20)
            writeLe16(central, 20)
            writeLe16(central, 0x0008)
            writeLe16(central, 0)
            writeLe16(central, 0)
            writeLe16(central, 0)
            writeLe32(central, crc)
            writeLe32(central, dados.size)
            writeLe32(central, dados.size)
            writeLe16(central, nomeBytes.size)
            writeLe16(central, 0)
            writeLe16(central, 0)
            writeLe16(central, 0)
            writeLe16(central, 0)
            writeLe32(central, 0)
            writeLe32(central, offset)
            central.write(nomeBytes)
        }

        val centralOffset = body.size()
        val centralBytes = central.toByteArray()
        body.write(centralBytes)

        // End of central directory record
        writeLe32(body, 0x06054B50)
        writeLe16(body, 0)
        writeLe16(body, 0)
        writeLe16(body, itens.size)
        writeLe16(body, itens.size)
        writeLe32(body, centralBytes.size)
        writeLe32(body, centralOffset)
        writeLe16(body, 0)

        return body.toByteArray()
    }
}
