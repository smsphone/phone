package app.phoneapps.calls.record;

import android.os.ParcelFileDescriptor;

// Служба Shizuku (RecordUserService): живёт в отдельном процессе с правами shell и отдаёт звук разговора.
interface IRecordService {
    // Код задан Shizuku: так он останавливает службу.
    void destroy() = 16777114;

    // Начать захват. Ответ — канал, из которого приложение читает PCM (16 бит, моно, RecordFormat.RATE).
    // Не получилось — IllegalStateException с причиной.
    ParcelFileDescriptor start() = 1;

    // Закончить: канал закрывается, приложение дочитывает остаток.
    void stop() = 2;

    // Откуда идёт звук сейчас: RecordFormat.SRC_*.
    int source() = 3;
}
