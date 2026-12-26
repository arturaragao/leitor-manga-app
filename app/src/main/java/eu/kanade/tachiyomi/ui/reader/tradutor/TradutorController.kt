package eu.kanade.tachiyomi.ui.reader.tradutor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Base64
import androidx.core.content.res.ResourcesCompat
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.presentation.manga.components.JujuMetaRepository
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max

// KMK -->
/**
 * Tradutor EN->PT (PLANO.md etapa 3): cliente da API do Worker (`/api/traducao/...`), cache do pacote
 * (memória + disco) e composição da página traduzida (original + patches + texto Gochi Hand).
 */
object TradutorController {

    enum class Estado { Nada, NaFila, Pronto }

    sealed interface ResultadoFila {
        /** [avisoHeaders]: a fonte usa Referer/cookies que o Colab não terá; a tradução pode falhar. */
        data class Ok(val avisoHeaders: Boolean) : ResultadoFila
        data class Erro(val motivo: String) : ResultadoFila
    }

    private val BASE get() = JujuMetaRepository.BASE_URL
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    /** PT ligado (vale para todos os capítulos que tiverem pacote). Os holders das páginas recompõem ao mudar. */
    val ativo = MutableStateFlow(false)

    /** Estado do capítulo aberto no leitor; null = desconhecido/indisponível (botão some). */
    val estado = MutableStateFlow<Estado?>(null)

    private val pacotes = ConcurrentHashMap<String, TradutorPacote>()
    private val ausentes = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    var sourceId: Long = 0L

    private val habilitado get() = BuildConfig.JUJU_APP_KEY.isNotBlank()

    fun capituloId(sourceId: Long, chapterUrl: String): String =
        MessageDigest.getInstance("SHA-1").digest((sourceId.toString() + chapterUrl).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun slug(titulo: String): String =
        titulo.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(100).ifEmpty { "obra" }

    private fun request(caminho: String) = Request.Builder()
        .url("$BASE/api/traducao/$caminho")
        .header("X-Juju-App-Key", BuildConfig.JUJU_APP_KEY)

    private suspend fun get(caminho: String): String? = try {
        Injekt.get<NetworkHelper>().client.newCall(request(caminho).build()).awaitSuccess().use { it.body.string() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun arquivo(capId: String) = File(File(Injekt.get<Application>().cacheDir, "tradutor"), "$capId.json")

    /** Pacote do capítulo: memória -> disco -> rede. null se não existe (lembrado até [atualizar]). */
    suspend fun pacote(capId: String): TradutorPacote? {
        if (!habilitado) return null
        pacotes[capId]?.let { return it }
        if (capId in ausentes) return null
        // Uma busca por vez: as outras páginas esperam e reaproveitam o resultado (sem N GETs iguais).
        return buscaPacote.withLock { pacoteSemTrava(capId) }
    }

    private val buscaPacote = Mutex()

    private suspend fun pacoteSemTrava(capId: String): TradutorPacote? {
        pacotes[capId]?.let { return it }
        if (capId in ausentes) return null
        return withIOContext {
            val f = arquivo(capId)
            val texto = if (f.exists()) {
                f.readText()
            } else {
                get("pacote/$sourceId/$capId")?.also {
                    runCatching {
                        f.parentFile?.mkdirs()
                        f.writeText(it)
                    }
                }
            }
            TradutorPacote.parse(texto ?: "")?.also { pacotes[capId] = it }
                ?: run {
                    ausentes.add(capId)
                    null
                }
        }
    }

    /** Reconsulta o estado do capítulo (pacote existente -> Pronto; senão pergunta o status da fila). */
    suspend fun atualizar(sourceId: Long, chapterUrl: String) {
        if (!habilitado) return
        this.sourceId = sourceId
        estado.value = null
        estado.value = estadoDe(sourceId, chapterUrl)
    }

    /** Estado de um capítulo sem mexer no estado do leitor; null = desconhecido. */
    suspend fun estadoDe(sourceId: Long, chapterUrl: String): Estado? {
        if (!habilitado) return null
        val capId = capituloId(sourceId, chapterUrl)
        ausentes.remove(capId)
        if (pacote(capId) != null) return Estado.Pronto
        val s = get("status/$sourceId/$capId")?.let {
            runCatching { json.parseToJsonElement(it).jsonObject["status"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        }
        return when (s) {
            "na_fila" -> Estado.NaFila
            "nada" -> Estado.Nada
            "pronto" -> Estado.NaFila // pronto no servidor mas pacote inacessível: segue como na fila
            else -> null
        }
    }

    /** Resolve as URLs das páginas pela source e enfileira o capítulo para o Colab. */
    suspend fun enfileirar(source: Source, manga: Manga, chapter: Chapter): ResultadoFila {
        if (!habilitado) return ResultadoFila.Erro("chave da API ausente neste build")
        return try {
            withIOContext {
                val paginas = source.getPageList(chapter.toSChapter())
                val urls = paginas.map { p ->
                    p.imageUrl ?: (source as? HttpSource)?.getImageUrl(p)
                        ?: return@withIOContext ResultadoFila.Erro("a fonte não expõe URL das imagens")
                }
                if (urls.isEmpty() || urls.any { !it.startsWith("https://") }) {
                    return@withIOContext ResultadoFila.Erro("páginas sem URL https (${urls.size} páginas)")
                }
                val capId = capituloId(manga.source, chapter.url)
                val body = buildJsonObject {
                    put("fonte", manga.source.toString())
                    put("capituloId", capId)
                    put("obra", slug(manga.title))
                    put("urlsPaginas", JsonArray(urls.map { JsonPrimitive(it) }))
                }.toString()
                val req = Request.Builder()
                    .url("$BASE/api/traducao/fila")
                    .header("X-Juju-App-Key", BuildConfig.JUJU_APP_KEY)
                    .post(body.toRequestBody(jsonMedia))
                    .build()
                Injekt.get<NetworkHelper>().client.newCall(req).awaitSuccess().close()
                val h = (source as? HttpSource)?.headers
                ResultadoFila.Ok(avisoHeaders = h != null && (h["Referer"] != null || h["Cookie"] != null))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResultadoFila.Erro(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Se PT está ligado e há pacote para a página, devolve a imagem composta; senão a própria [source]. */
    suspend fun aplicar(page: ReaderPage, source: BufferedSource): BufferedSource {
        if (!ativo.value) return source
        return try {
            val capId = capituloId(sourceId, page.chapter.chapter.url)
            val pg = pacote(capId)?.paginas?.firstOrNull { it.indice == page.index }
            if (pg == null || pg.regioes.isEmpty()) source else renderizar(source, pg) ?: source
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            source
        }
    }

    private val typeface: Typeface by lazy {
        ResourcesCompat.getFont(Injekt.get<Application>(), R.font.gochi_hand) ?: Typeface.DEFAULT
    }

    private fun cor(hex: String, padrao: Int) = try {
        Color.parseColor(hex)
    } catch (_: Exception) {
        padrao
    }

    private fun renderizar(source: BufferedSource, pg: TradutorPacote.Pagina): BufferedSource? {
        val opts = BitmapFactory.Options().apply { inMutable = true }
        val bmp = BitmapFactory.decodeStream(source.peek().inputStream(), null, opts) ?: return null
        val canvas = Canvas(bmp)
        canvas.scale(bmp.width / pg.w.toFloat(), bmp.height / pg.h.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = this@TradutorController.typeface
            textAlign = Paint.Align.CENTER
            strokeJoin = Paint.Join.ROUND
        }
        val medir: (String, Int) -> Double = { t, tam ->
            paint.textSize = tam.toFloat()
            paint.measureText(t).toDouble()
        }
        for (r in pg.regioes) {
            r.patch?.let {
                val bytes = Base64.decode(it, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { p ->
                    canvas.drawBitmap(p, r.x.toFloat(), r.y.toFloat(), null)
                    p.recycle()
                }
            }
            val cx = r.caixa_texto
            val res = TradutorLayout.ajustar(r.pt, cx.w, cx.h, r.fonte_px, medir)
            val tam = res.tam
            paint.textSize = tam.toFloat()
            val contorno = max(1, Math.rint(tam / 14.0).toInt())
            val corTexto = cor(r.cor, Color.BLACK)
            val corContorno = cor(r.contorno, Color.WHITE)
            for (l in res.linhas) {
                val x = (cx.x + l.cx).toFloat()
                val y = (cx.y + l.cy + TradutorLayout.ALTURA_CAIXA_ALTA * tam / 2).toFloat()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = contorno * 2f // PIL stroke_width = raio externo; o miolo é coberto pelo preenchimento
                paint.color = corContorno
                canvas.drawText(l.texto, x, y, paint)
                paint.style = Paint.Style.FILL
                paint.color = corTexto
                canvas.drawText(l.texto, x, y, paint)
            }
        }
        val out = Buffer()
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out.outputStream())
        bmp.recycle()
        return out
    }
}
// KMK <--
