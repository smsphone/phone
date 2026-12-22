-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# TDLib: JNI создаёт объекты TdApi по имени класса и пишет поля напрямую — ничего не переименовывать и не выкидывать.
-keep class org.drinkless.tdlib.** { *; }

# VoLTE (volte/): службу Shizuku создаёт по имени класса в процессе shell — нужен конструктор без параметров.
-keep class app.phoneapps.calls.volte.VolteUserService { <init>(); *; }
-keep class app.phoneapps.calls.volte.VolteBroker { <init>(); }
# Запись звонков (record/): то же самое — службу создаёт Shizuku по имени класса.
-keep class app.phoneapps.calls.record.RecordUserService { <init>(); *; }
# HiddenApiBypass читает поля своих вспомогательных классов через Unsafe по смещениям — не трогать.
-keep class org.lsposed.hiddenapibypass.** { *; }
