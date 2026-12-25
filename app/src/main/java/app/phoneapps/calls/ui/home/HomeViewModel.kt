package app.phoneapps.calls.ui.home

import android.app.Application
import android.provider.ContactsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.phoneapps.calls.BuildConfig
import app.phoneapps.calls.CallsApp
import app.phoneapps.calls.demo.DemoMode
import app.phoneapps.calls.data.ContactOrder
import app.phoneapps.calls.data.SettingsBackup
import app.phoneapps.calls.data.HiddenContacts
import app.phoneapps.calls.data.HiddenNumber
import app.phoneapps.calls.data.LogEntry
import app.phoneapps.calls.data.Recents
import app.phoneapps.calls.data.SilencedCall
import app.phoneapps.calls.data.TelegramNames
import app.phoneapps.calls.data.contentChanges
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.Numbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Состояние вкладок «Недавние», «Контакты», «Тихие» и открытой карточки номера.
 * Всё читается в фоне (Dispatchers.IO); экраны только рисуют готовые списки.
 * Вкладка грузится, пока её кто-то смотрит (WhileSubscribed), последний результат остаётся в кеше.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as CallsApp).container
    private val order = ContactOrder(app)

    /** Номер «поколения» данных: растёт на событиях (возврат в приложение, ответ Telegram, правка номера). */
    private val generation = MutableStateFlow(0)

    /** Перечитать журнал и «Тихие». */
    fun refresh() {
        generation.update { it + 1 }
        viewModelScope.launch(Dispatchers.IO) { newMissed.value = Recents.newMissedCount(getApplication()) }
    }

    /** Сколько новых пропущенных — значок на вкладке «Недавние». */
    val newMissed = kotlinx.coroutines.flow.MutableStateFlow(0)

    /**
     * Пользователь посмотрел «Недавние»: пропущенные больше не новые, уведомление убирается.
     * Список не перечитываем — подсветка остаётся, пока экран открыт, и пропадает при следующем открытии.
     */
    fun markSeen() {
        newMissed.value = 0
        viewModelScope.launch(Dispatchers.IO) { Recents.markSeen(getApplication()) }
    }

    /** Грузит заново только при новом поколении: повторная подписка (смена вкладки) берёт кеш. */
    private fun <T> onEachGeneration(initial: T, load: suspend () -> T): StateFlow<T> {
        var loaded = -1
        return generation.filter { it != loaded }
            .mapLatest { g -> withContext(Dispatchers.IO) { load() }.also { loaded = g } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)
    }

    val recents: StateFlow<List<Pair<LogEntry, CallerInfo>>> = onEachGeneration(emptyList()) {
        val ctx = getApplication<Application>()
        // Просмотренными пропущенные отмечает только сама вкладка «Недавние» (markSeen), не загрузка списка.
        newMissed.value = Recents.newMissedCount(ctx)
        val hidden = c.store.hiddenKeys()
        // В Telegram спрашиваем только 10 самых свежих незнакомых номеров; остальные — из кеша (лимит 20 запросов в час).
        val asked = HashSet<String>()
        Recents.load(ctx).map { e ->
            val k = Numbers.key(e.number)
            val ask = k.isNotEmpty() && (k in asked || asked.size < 10)
            val i = c.identify.info(e.number, hidden = hidden, askTg = ask)
            if (ask && i.contactName == null) asked += k
            e to i
        }
    }

    val silent: StateFlow<Pair<List<Pair<SilencedCall, CallerInfo>>, List<HiddenNumber>>> =
        onEachGeneration(emptyList<Pair<SilencedCall, CallerInfo>>() to emptyList()) {
            val keys = c.store.hiddenKeys()
            // Сведения о номере нужны нажатию и меню (контакт, спам, скрытый номер); в Telegram отсюда не спрашиваем.
            (if (BuildConfig.DEMO) DemoMode.silenced() + c.store.silenced() else c.store.silenced())
                .map { it to c.identify.info(it.number, hidden = keys, askTg = false) } to c.store.hidden()
        }

    // Контакты меняются (в т.ч. когда WhatsApp/Telegram досинхронизировали свои записи) — список обновляется сам,
    // с паузой 400 мс, чтобы пачка изменений дала одно чтение. Скрытые контакты — свой поток из хранилища.
    internal val contacts: StateFlow<ContactsData> = merge(
        if (BuildConfig.DEMO) kotlinx.coroutines.flow.emptyFlow() else getApplication<Application>().contentResolver.contentChanges(ContactsContract.Contacts.CONTENT_URI),
        flow { emitAll(HiddenContacts.store.all) }.drop(1).map { }.flowOn(Dispatchers.IO),
        // Импорт настроек мог поменять свой порядок контактов.
        SettingsBackup.imported.drop(1).map { },
    )
        .debounce(400)
        .onStart { emit(Unit) }
        .mapLatest { loadContacts(getApplication(), order) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ContactsData())

    private val _detail = MutableStateFlow<CallerInfo?>(null)
    /** Открытая карточка номера (нижний лист). */
    val detail: StateFlow<CallerInfo?> = _detail.asStateFlow()
    private var detailJob: Job? = null

    init {
        // Нашлось имя в Telegram — перечитать списки (с паузой, чтобы пачка ответов дала одно обновление).
        viewModelScope.launch { TelegramNames.found.collect { delay(300); refresh() } }
        // Скрытые контакты изменились — перечитать журнал (имена в нём).
        viewModelScope.launch { flow { emitAll(HiddenContacts.store.all) }.drop(1).flowOn(Dispatchers.IO).collect { refresh() } }
        // Импорт настроек — перечитать «Тихие» и журнал (номера без звука).
        viewModelScope.launch { SettingsBackup.imported.drop(1).collect { refresh() } }
    }

    fun show(info: CallerInfo) { detailJob?.cancel(); _detail.value = info }

    fun open(number: String) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch { _detail.value = withContext(Dispatchers.IO) { c.identify.info(number) } }
    }

    fun closeDetail() { detailJob?.cancel(); _detail.value = null }

    /** Перечитать сведения о номере, если его карточка всё ещё открыта. */
    private fun reloadDetail(raw: String) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            val i = withContext(Dispatchers.IO) { c.identify.info(raw) }
            if (_detail.value?.raw == raw) _detail.value = i
        }
    }

    /** «Звонить без звука» / «Вернуть звук» из карточки номера. */
    fun toggleHidden(info: CallerInfo) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val k = Numbers.key(info.raw)
                if (info.userHidden) c.store.unhide(k) else c.store.hide(k, info.raw)
            }
            refresh(); reloadDetail(info.raw)
        }
    }

    fun unhide(key: String) {
        viewModelScope.launch { withContext(Dispatchers.IO) { c.store.unhide(key) }; refresh() }
    }

    /**
     * «Сделать скрытым»: контакт переносится в звонилку и удаляется из книги телефона.
     * onResult — текст для всплывающего сообщения.
     */
    fun makeHidden(contactId: Long, raw: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val r = runCatching { HiddenContacts.hide(getApplication(), contactId) }
            onResult(r.fold({ "Контакт скрыт: другие приложения его больше не видят" }, { "Не удалось скрыть: " + (it.message ?: it.javaClass.simpleName) }))
            c.identify.clearCache(); refresh(); reloadDetail(raw)
        }
    }

    /** «Сделать обычным»: контакт возвращается в книгу телефона (его снова видят другие приложения). */
    fun makeVisible(hiddenId: Long, raw: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val r = runCatching { HiddenContacts.unhide(getApplication(), hiddenId) }
            onResult(r.fold({ "Контакт перенесён в контакты телефона" }, { "Не удалось перенести: " + (it.message ?: it.javaClass.simpleName) }))
            c.identify.clearCache(); refresh(); reloadDetail(raw)
        }
    }

    /** «Удалить» в меню строки «Недавних». */
    fun deleteEntry(e: LogEntry, onFail: () -> Unit) {
        viewModelScope.launch { if (!withContext(Dispatchers.IO) { Recents.deleteEntry(getApplication(), e.ids) }) onFail(); refresh() }
    }

    /** «Удалить» в меню строки «Тихих»: сам журнал звонков не меняется. */
    fun deleteSilenced(e: SilencedCall) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { if (BuildConfig.DEMO) DemoMode.deleteCalls(listOf(e.id)) else c.store.deleteSilenced(e.id) }
            refresh()
        }
    }

    fun deleteFromLog(raw: String) {
        closeDetail()
        viewModelScope.launch { withContext(Dispatchers.IO) { Recents.delete(getApplication(), raw) }; refresh() }
    }
}
