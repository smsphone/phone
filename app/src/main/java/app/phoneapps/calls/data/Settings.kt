package app.phoneapps.calls.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

enum class ThemeMode { SYSTEM, LIGHT, DARK }

val SEED_COLORS = listOf(
    0xFF2E7D5B.toInt(), 0xFF4A6FE3.toInt(), 0xFF00897B.toInt(), 0xFF7E57C2.toInt(),
    0xFFD81B60.toInt(), 0xFFF4511E.toInt(), 0xFFFFB300.toInt(), 0xFF607D8B.toInt(),
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val seedColor: Int = SEED_COLORS[0],
    val amoled: Boolean = false,
    val fontScale: Float = 1f,
    /** Номера, похожие на банковские (9000, +900, 7900…), звонят без звука. */
    val silenceLookalikes: Boolean = true,
    /** Все незнакомые номера (не из контактов) звонят без звука. */
    val silenceUnknown: Boolean = false,
    /** Скрытые номера (без определителя) звонят без звука. */
    val silenceWithheld: Boolean = false,
    /** Спам по офлайн-базе (YACB: жалоб ≥ 5 и втрое больше хороших оценок) звонит без звука. */
    val silenceDbSpam: Boolean = true,
    val bankLabels: Boolean = true,
    val dialpadTones: Boolean = true,
    /** Входящий открывается на весь экран; выкл — только уведомление сверху. */
    val fullScreenIncoming: Boolean = true,
    /** Нарастающий звонок: 0 — выкл, 1 — системный (Pixel и др.), 2 — силами приложения. */
    val rampMode: Int = RAMP_APP,
    val rampSeconds: Int = 15,
    /** Нажатие на строку «Недавних», «Контактов» и «Тихих»: TAP_* (ui/home/RowActions.kt). */
    val contactTap: Int = 0,
    /** Сортировка контактов: 0 — А–Я, 1 — частые, 2 — свой порядок. */
    val contactSort: Int = 0,
    /** «Изменить контакт»: 0 — системное «Изменить контакт», 1 — свой редактор. */
    val contactEditor: Int = 0,
    /** Показывать WhatsApp/Telegram у контактов (по записям, которые мессенджеры сами добавили в контакты). */
    val showMessengers: Boolean = true,
    /** Аватарки из уведомлений WhatsApp (нужен «Доступ к уведомлениям»). Текст сообщений не читается. */
    val messengerPhotos: Boolean = true,
    /** Собранные и добавленные фото записывать и в контакт телефона (тогда их видят и другие приложения). */
    val photosToContacts: Boolean = true,
    /** Порядок вкладок внизу экрана (id из TAB_IDS). */
    val tabOrder: List<String> = TAB_IDS,
    /** Вкладка, которая открывается при запуске. */
    val startTab: String = TAB_IDS[0],
    /** «Всегда со звуком»: ключи номеров (Numbers.key). Звонят и на беззвучном, и в «Не беспокоить», и в тихом режиме. */
    val ringAlways: Set<String> = emptySet(),
    /** Чёрный список: ключи номеров (Numbers.key). Звонки с них сбрасываются; добавляет только сам человек. */
    val blocked: Set<String> = emptySet(),
    /** Кто ещё «всегда со звуком»: 0 — только отмеченные номера, 1 — и избранные контакты, 2 — и все контакты. */
    val alwaysScope: Int = ALWAYS_MARKED,
    /** Громкость, когда «всегда со звуком» звонит на беззвучном телефоне, % от максимума. */
    val alwaysVolume: Int = 70,
    /** Тихий режим для всех: 0 — выкл, 1 — по расписанию, 2 — всегда. */
    val quietMode: Int = QUIET_OFF,
    /** Расписание тихого режима: с quietFrom до quietTo (минуты от полуночи) по дням quietDays (бит 0 — Пн). */
    val quietFrom: Int = 23 * 60,
    val quietTo: Int = 7 * 60,
    val quietDays: Int = 0x7F,
    /** В тихом режиме контакты звонят со звуком. */
    val quietContacts: Boolean = false,
    /** В тихом режиме звонит повторный звонок с того же номера в течение 3 минут. */
    val quietRepeat: Boolean = true,
    /** Запись разговоров через Shizuku (record/): 0 — выкл, 1 — по кнопке, 2 — незнакомые сами, 3 — все сами. */
    val recordMode: Int = REC_OFF,
    /** Закреплённые контакты (Pins): ключи номеров, вверху вкладки «Контакты» в порядке закрепления. */
    val pinned: List<String> = emptyList(),
    /** Отсчёт перед звонком, секунды; 0 — звонить сразу (CallPauses). */
    val callPause: Int = 3,
    /** Свой отсчёт у отдельных людей: ключ номера (Numbers.key) → секунды. */
    val callPauseBy: Map<String, Int> = emptyMap(),
) {
    /** Порядок вкладок без мусора: неизвестные id убраны, недостающие добавлены в конец. */
    val tabs: List<String> get() = (tabOrder.filter { it in TAB_IDS } + TAB_IDS).distinct()
}

/** Вкладки главного экрана и их названия. */
val TAB_IDS = listOf("RECENT", "CONTACTS", "SILENT")
val TAB_TITLES = mapOf("RECENT" to "Недавние", "CONTACTS" to "Контакты", "SILENT" to "Тихие")

/** Что делает нажатие на строку списка. */
const val TAP_DETAILS = 0
const val TAP_CALL = 1
const val TAP_SMS = 2
const val TAP_WHATSAPP = 3
const val TAP_TELEGRAM = 4

const val RAMP_OFF = 0
const val RAMP_SYSTEM = 1
const val RAMP_APP = 2

const val ALWAYS_MARKED = 0
const val ALWAYS_STARRED = 1
const val ALWAYS_ALL_CONTACTS = 2

const val QUIET_OFF = 0
const val QUIET_SCHEDULE = 1
const val QUIET_ALWAYS = 2

const val REC_OFF = 0
const val REC_BUTTON = 1
const val REC_UNKNOWN = 2
const val REC_ALL = 3

private val Context.ds by preferencesDataStore("settings")

class SettingsRepo(private val ctx: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val dyn = booleanPreferencesKey("dynamic")
        val seed = intPreferencesKey("seed")
        val amoled = booleanPreferencesKey("amoled")
        val font = floatPreferencesKey("font")
        val look = booleanPreferencesKey("silence_lookalikes")
        val unknown = booleanPreferencesKey("silence_unknown")
        val withheld = booleanPreferencesKey("silence_withheld")
        val dbSpam = booleanPreferencesKey("silence_db_spam")
        val labels = booleanPreferencesKey("bank_labels")
        val tones = booleanPreferencesKey("dial_tones")
        val full = booleanPreferencesKey("full_screen_incoming")
        val ramp = intPreferencesKey("ramp_mode")
        val rampS = intPreferencesKey("ramp_seconds")
        val tap = intPreferencesKey("contact_tap")
        val sort = intPreferencesKey("contact_sort")
        val editor = intPreferencesKey("contact_editor")
        val msgr = booleanPreferencesKey("show_messengers")
        val mPhotos = booleanPreferencesKey("messenger_photos")
        val toContacts = booleanPreferencesKey("photos_to_contacts")
        val tabOrder = stringPreferencesKey("tab_order")
        val startTab = stringPreferencesKey("start_tab")
        val ringAlways = stringPreferencesKey("ring_always")
        val blocked = stringPreferencesKey("blocked")
        val alwaysScope = intPreferencesKey("always_scope")
        val alwaysVolume = intPreferencesKey("always_volume")
        val quietMode = intPreferencesKey("quiet_mode")
        val quietFrom = intPreferencesKey("quiet_from")
        val quietTo = intPreferencesKey("quiet_to")
        val quietDays = intPreferencesKey("quiet_days")
        val quietContacts = booleanPreferencesKey("quiet_contacts")
        val quietRepeat = booleanPreferencesKey("quiet_repeat")
        val recordMode = intPreferencesKey("record_mode")
        val pinned = stringPreferencesKey("pinned")
        val callPause = intPreferencesKey("call_pause")
        val callPauseBy = stringPreferencesKey("call_pause_by")
    }

    val flow: Flow<AppSettings> = ctx.ds.data.catch { emit(emptyPreferences()) }.map { read(it) }
    suspend fun current(): AppSettings = flow.first()
    /** Для службы проверки звонков: ответ нужен за секунды, чтение DataStore быстрое. */
    fun blocking(): AppSettings = runBlocking { current() }

    suspend fun update(f: (AppSettings) -> AppSettings) {
        ctx.ds.edit { p ->
            val s = f(read(p))
            p[K.theme] = s.themeMode.name; p[K.dyn] = s.dynamicColor; p[K.seed] = s.seedColor; p[K.amoled] = s.amoled
            p[K.font] = s.fontScale; p[K.look] = s.silenceLookalikes; p[K.unknown] = s.silenceUnknown
            p[K.withheld] = s.silenceWithheld; p[K.dbSpam] = s.silenceDbSpam; p[K.labels] = s.bankLabels; p[K.tones] = s.dialpadTones
            p[K.full] = s.fullScreenIncoming; p[K.ramp] = s.rampMode; p[K.rampS] = s.rampSeconds; p[K.tap] = s.contactTap; p[K.sort] = s.contactSort; p[K.editor] = s.contactEditor; p[K.msgr] = s.showMessengers
            p[K.mPhotos] = s.messengerPhotos; p[K.toContacts] = s.photosToContacts
            p[K.tabOrder] = s.tabs.joinToString(","); p[K.startTab] = s.startTab
            p[K.ringAlways] = s.ringAlways.sorted().joinToString(","); p[K.alwaysScope] = s.alwaysScope; p[K.alwaysVolume] = s.alwaysVolume
            p[K.quietMode] = s.quietMode; p[K.quietFrom] = s.quietFrom; p[K.quietTo] = s.quietTo; p[K.quietDays] = s.quietDays
            p[K.quietContacts] = s.quietContacts; p[K.quietRepeat] = s.quietRepeat; p[K.recordMode] = s.recordMode
            p[K.pinned] = s.pinned.joinToString(",")
            p[K.callPause] = s.callPause; p[K.callPauseBy] = CallPauses.encode(s.callPauseBy)
            p[K.blocked] = s.blocked.sorted().joinToString(",")
        }
    }

    /** По умолчанию: если в системе уже включён плавный звонок — он, иначе своими силами. */
    private fun defaultRamp() = if (app.phoneapps.calls.incall.RingRamp.systemRampOn(ctx) == true) RAMP_SYSTEM else RAMP_APP

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            themeMode = p[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.themeMode,
            dynamicColor = p[K.dyn] ?: d.dynamicColor, seedColor = p[K.seed] ?: d.seedColor, amoled = p[K.amoled] ?: d.amoled,
            fontScale = p[K.font] ?: d.fontScale, silenceLookalikes = p[K.look] ?: d.silenceLookalikes,
            silenceUnknown = p[K.unknown] ?: d.silenceUnknown, silenceWithheld = p[K.withheld] ?: d.silenceWithheld, silenceDbSpam = p[K.dbSpam] ?: d.silenceDbSpam,
            bankLabels = p[K.labels] ?: d.bankLabels, dialpadTones = p[K.tones] ?: d.dialpadTones,
            fullScreenIncoming = p[K.full] ?: d.fullScreenIncoming, rampMode = p[K.ramp] ?: defaultRamp(), rampSeconds = p[K.rampS] ?: d.rampSeconds,
            contactTap = p[K.tap] ?: d.contactTap, contactSort = p[K.sort] ?: d.contactSort, contactEditor = p[K.editor] ?: d.contactEditor, showMessengers = p[K.msgr] ?: d.showMessengers,
            messengerPhotos = p[K.mPhotos] ?: d.messengerPhotos, photosToContacts = p[K.toContacts] ?: d.photosToContacts,
            tabOrder = p[K.tabOrder]?.split(',')?.filter { it.isNotBlank() } ?: d.tabOrder,
            startTab = p[K.startTab]?.takeIf { it in TAB_IDS } ?: d.startTab,
            ringAlways = p[K.ringAlways]?.split(',')?.filter { it.isNotBlank() }?.toSet() ?: d.ringAlways,
            blocked = p[K.blocked]?.split(',')?.filter { it.isNotBlank() }?.toSet() ?: d.blocked,
            alwaysScope = p[K.alwaysScope] ?: d.alwaysScope, alwaysVolume = p[K.alwaysVolume] ?: d.alwaysVolume,
            quietMode = p[K.quietMode] ?: d.quietMode, quietFrom = p[K.quietFrom] ?: d.quietFrom, quietTo = p[K.quietTo] ?: d.quietTo,
            quietDays = p[K.quietDays] ?: d.quietDays, quietContacts = p[K.quietContacts] ?: d.quietContacts, quietRepeat = p[K.quietRepeat] ?: d.quietRepeat,
            recordMode = p[K.recordMode] ?: d.recordMode,
            pinned = p[K.pinned]?.split(',')?.filter { it.isNotBlank() } ?: d.pinned,
            callPause = p[K.callPause] ?: d.callPause, callPauseBy = p[K.callPauseBy]?.let(CallPauses::decode) ?: d.callPauseBy,
        )
    }
}
