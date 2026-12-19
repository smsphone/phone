-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# TDLib: JNI создаёт объекты TdApi по имени класса и пишет поля напрямую — ничего не переименовывать и не выкидывать.
-keep class org.drinkless.tdlib.** { *; }
