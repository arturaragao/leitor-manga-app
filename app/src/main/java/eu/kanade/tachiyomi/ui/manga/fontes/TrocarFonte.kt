package eu.kanade.tachiyomi.ui.manga.fontes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import mihon.domain.migration.models.MigrationFlag
import mihon.domain.migration.usecases.MigrateMangaUseCase
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.interactor.SetCustomMangaInfo
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Artur: "Ler aqui" em "Fontes desta obra". A obra da biblioteca passa a ser lida por outra fonte SEM entrar de novo
 * na biblioteca: usa a migração do app ([MigrateMangaUseCase], substituindo) para levar capítulos lidos (por número,
 * com histórico e marcadores), categorias, rastreadores, capa e nome personalizados e anotações. A entrada antiga
 * sai da biblioteca, mas fica no grupo da obra ([ObraGrupo]) com os capítulos dela, para poder voltar.
 */
object TrocarFonte {

    /** O que dá para escolher levar (EXTRA = ajustes de leitura/capítulos da obra, vai sempre). */
    val OPCOES = listOf(
        MigrationFlag.CHAPTER,
        MigrationFlag.CATEGORY,
        MigrationFlag.TRACK,
        MigrationFlag.CUSTOM_COVER,
        MigrationFlag.NOTES,
    )

    private val prefs get() = Injekt.get<PreferenceStore>()
    private fun naoPerguntarPref() = prefs.getBoolean(Preference.appStateKey("artur_troca_fonte_nao_perguntar"), false)
    private fun flagsPref() =
        prefs.getInt(Preference.appStateKey("artur_troca_fonte_flags"), MigrationFlag.toBit(OPCOES.toSet()))

    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun perguntar(): Boolean = !naoPerguntarPref().get()

    fun flagsSalvas(): Set<MigrationFlag> = MigrationFlag.fromBit(flagsPref().get()).intersect(OPCOES.toSet())

    fun salvar(flags: Set<MigrationFlag>, naoPerguntar: Boolean) {
        flagsPref().set(MigrationFlag.toBit(flags))
        naoPerguntarPref().set(naoPerguntar)
    }

    /**
     * Roda no escopo do app (sair da página não interrompe a troca no meio). Devolve a obra nova (já na biblioteca)
     * ou null se falhou (ex.: fonte sem rede); nesse caso a biblioteca continua com a entrada antiga.
     */
    fun trocar(
        atual: Manga,
        sourceId: Long,
        url: String,
        titulo: String,
        flags: Set<MigrationFlag>,
        chaveGrupo: String?,
    ): Deferred<Manga?> = escopo.async {
        try {
            val alvo = Injekt.get<NetworkToLocalManga>()(
                Manga.create().copy(url = url, ogTitle = titulo, source = sourceId),
                updateInfo = false,
            )
            if (alvo.id == atual.id) return@async null
            // as duas no mesmo grupo: a antiga continua ligada (leitura e capa) e dá para voltar a ela
            (ObraGrupo.chaveDe(atual.id) ?: chaveGrupo)?.let { chave ->
                ObraGrupo.registrar(chave, atual.id)
                ObraGrupo.registrar(chave, alvo.id)
            }
            val usar = flags.intersect(OPCOES.toSet()) + MigrationFlag.EXTRA
            Injekt.get<MigrateMangaUseCase>()(atual, alvo, replace = true, presetFlags = usar)
            // a migração engole erros: confere se a obra nova entrou de fato na biblioteca
            val nova = Injekt.get<GetManga>().await(alvo.id)?.takeIf { it.favorite } ?: return@async null
            if (MigrationFlag.CUSTOM_COVER in usar) copiarNome(atual.id, nova.id)
            nova
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("Trocar fonte da obra falhou", e)
            null
        }
    }

    /** O nome escolhido em "Capa e nome" vai junto (a migração só leva a capa personalizada). */
    private fun copiarNome(deId: Long, paraId: Long) {
        val getCustom = Injekt.get<GetCustomMangaInfo>()
        val nome = getCustom.get(deId)?.title?.takeIf { it.isNotBlank() } ?: return
        val atual = getCustom.get(paraId) ?: CustomMangaInfo(paraId, null)
        Injekt.get<SetCustomMangaInfo>().set(atual.copy(title = nome))
    }
}

/** Diálogo curto (só na 1ª vez, ou até marcar "Não perguntar de novo"): o que levar para a fonte nova. */
@Composable
fun TrocarFonteDialog(
    nomeFonte: String,
    onConfirmar: (flags: Set<MigrationFlag>, naoPerguntar: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var flags by remember { mutableStateOf(TrocarFonte.flagsSalvas()) }
    var naoPerguntar by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(KMR.strings.trocar_fonte_titulo, nomeFonte)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(KMR.strings.trocar_fonte_explica),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TrocarFonte.OPCOES.forEach { flag ->
                    LabeledCheckbox(
                        label = stringResource(rotulo(flag)),
                        checked = flag in flags,
                        onCheckedChange = { flags = if (it) flags + flag else flags - flag },
                    )
                }
                HorizontalDivider()
                LabeledCheckbox(
                    label = stringResource(KMR.strings.trocar_fonte_nao_perguntar),
                    checked = naoPerguntar,
                    onCheckedChange = { naoPerguntar = it },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirmar(flags, naoPerguntar) }) {
                Text(stringResource(KMR.strings.fontes_obra_ler_aqui))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(KMR.strings.trocar_fonte_cancelar)) }
        },
    )
}

private fun rotulo(flag: MigrationFlag) = when (flag) {
    MigrationFlag.CHAPTER -> KMR.strings.trocar_fonte_capitulos
    MigrationFlag.CATEGORY -> KMR.strings.trocar_fonte_categorias
    MigrationFlag.TRACK -> KMR.strings.trocar_fonte_rastreio
    MigrationFlag.CUSTOM_COVER -> KMR.strings.trocar_fonte_capa_nome
    else -> KMR.strings.trocar_fonte_anotacoes
}
// KMK <--
