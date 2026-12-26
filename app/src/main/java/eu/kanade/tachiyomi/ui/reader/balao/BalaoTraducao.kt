package eu.kanade.tachiyomi.ui.reader.balao

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/** Tradução (ML Kit, modelo baixado uma vez) e dicionário (Wiktionary) do toque longo no balão. */
object BalaoTraducao {

    /** Idioma de origem: detectado quando o texto é longo o bastante; senão (ou se incerto) inglês. */
    suspend fun detectarOrigem(texto: String): String {
        if (texto.length < 12) return TranslateLanguage.ENGLISH
        val tag = runCatching {
            LanguageIdentification.getClient().use { it.identifyLanguage(texto).aguardar() }
        }.getOrNull()
        return tag?.takeIf { it != "und" }?.let { TranslateLanguage.fromLanguageTag(it) } ?: TranslateLanguage.ENGLISH
    }

    /** true se falta baixar algum modelo para [origem] → português (para mostrar o aviso de ~30 MB). */
    suspend fun precisaBaixar(origem: String): Boolean {
        if (origem == TranslateLanguage.PORTUGUESE) return false
        val gerente = RemoteModelManager.getInstance()
        return listOf(origem, TranslateLanguage.PORTUGUESE).any {
            !gerente.isModelDownloaded(TranslateRemoteModel.Builder(it).build()).aguardar()
        }
    }

    /** Traduz vários textos de uma vez (um único tradutor); mantém a ordem. Lança em erro. */
    suspend fun traduzir(textos: List<String>, origem: String): List<String> {
        if (origem == TranslateLanguage.PORTUGUESE) return textos
        val opts = TranslatorOptions.Builder()
            .setSourceLanguage(origem)
            .setTargetLanguage(TranslateLanguage.PORTUGUESE)
            .build()
        return Translation.getClient(opts).use { tradutor ->
            tradutor.downloadModelIfNeeded(DownloadConditions.Builder().build()).aguardar()
            textos.map { tradutor.translate(BalaoLogic.normalizarCaixa(it)).aguardar() }
        }
    }

    /** Definições em inglês do Wiktionary; lista vazia = sem verbete. Lança em erro de rede. */
    suspend fun definicoes(palavra: String): List<BalaoLogic.Entrada> {
        val req = GET(BalaoLogic.urlWiktionary(palavra))
        val client = Injekt.get<NetworkHelper>().client
        return try {
            val json = client.newCall(req).awaitSuccess().use { it.body.string() }
            BalaoLogic.parseWiktionary(json)
        } catch (e: eu.kanade.tachiyomi.network.HttpException) {
            if (e.code == 404) emptyList() else throw e
        }
    }
}
// KMK <--
