package app.phoneapps.calls.volte;

import android.content.ComponentName;
import android.os.Bundle;

// Служба Shizuku (VolteUserService): живёт в отдельном процессе с правами shell (или root).
// Схема взята из Pixel IMS (kyujin-cho/pixel-volte-patch, GPL-3.0), см. NOTICE.md.
interface IVolteService {
    // Код задан Shizuku: так он останавливает службу.
    void destroy() = 16777114;

    // Запускает VolteBroker (instrumentation этого же приложения, без перезапуска процесса) из процесса shell
    // вместе с UiAutomationConnection, которым владеет shell: так брокер может принять права shell
    // через UiAutomation.adoptShellPermissionIdentity(). null — запущено, иначе текст ошибки.
    String startBroker(in ComponentName component, in Bundle args, int userId) = 1;

    // IMS зарегистрирован для подписки: 1 — да, 0 — нет, -1 — узнать не удалось.
    int imsRegistered(int subId) = 2;

    // Перезапуск IMS на слоте SIM. null — получилось, иначе текст ошибки.
    String resetIms(int slotIndex) = 3;

    // ITelephony.setImsProvisioningInt(subId, KEY_VOIMS_OPT_IN_STATUS = 68, value). null — получилось.
    String setVoimsOptIn(int subId, int value) = 4;

    // Системный переключатель «Звонки по 4G / VoLTE» (volte_vt_enabled в базе подписок). null — получилось.
    String setAdvancedCalling(int subId, boolean enabled) = 5;
}
