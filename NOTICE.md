# Сторонние компоненты и данные

Код «Телефона» распространяется по лицензии GNU GPL версии 3 (`LICENSE`). Ниже перечислено то, что написано или собрано не нами и входит в приложение: библиотеки, наборы данных и логотипы, с их источниками и условиями. Подробности по каждому слою офлайн-базы номеров (ссылки, даты снимков, SHA-256, счётчики) лежат в `app/src/main/assets/phonedb_manifest.json`, а в приложении их показывает файл `phonedb_sources_ru.txt`.

## Библиотеки

- **TDLib 1.8.56** (Telegram Database Library, © Telegram FZ-LLC и др.): Boost Software License 1.0 (BSL-1.0). Подключается сборкой `com.github.tdlibx:td` с JitPack (https://github.com/tdlibx/td), в репозитории не хранится. Нужна модулю «Имена из Telegram».
- **AndroidX, Jetpack Compose, Material Components for Android, Kotlin, kotlinx.coroutines**: Apache License 2.0. Подключаются через Gradle, в репозитории не хранятся.
- **Shizuku API** (`dev.rikka.shizuku:api` и `provider` 13.1.5, © RikkaApps, https://github.com/RikkaApps/Shizuku-API): Apache License 2.0. Подключается через Gradle. Нужна функциям «Звонки по LTE (VoLTE)» и «Запись звонков».
- **HiddenApiBypass** (`org.lsposed.hiddenapibypass:hiddenapibypass` 6.1, © LSPosed, https://github.com/LSPosed/AndroidHiddenApiBypass): Apache License 2.0. Подключается через Gradle. Нужна той же функции: системный `CarrierConfigManager.overrideConfig` обычному приложению скрыт.
- **Gradle Wrapper** (`gradle/wrapper/gradle-wrapper.jar`): Apache License 2.0.

## Заимствованный код

- **Pixel IMS** (`dev.bluehouse.enablevolte`, версия 1.5.0, © kyujin-cho и участники проекта, https://github.com/kyujin-cho/pixel-volte-patch): GNU GPL версии 3, как и «Телефон». На его коде основана папка `app/src/main/java/app/phoneapps/calls/volte/`: служба Shizuku (`VolteUserService`, `IVolteService.aidl`; из `PrivilegedService` и `InstrumentationStarter`), брокер с правами shell через UiAutomation (`VolteBroker`; из `BrokerInstrumentation`), проверка регистрации IMS и перезапуск IMS (из `Moder` и `ImsRegistrationCheck`). Код переписан под этот проект. Мысль выставлять VoIMS opt-in (`setImsProvisioningInt`, ключ 68) — из обсуждения #522 того же проекта.
- **scrcpy** (© Genymobile, Romain Vimont, https://github.com/Genymobile/scrcpy): Apache License 2.0. Из него способ открыть AudioRecord из процесса shell с контекстом `com.android.shell` (`record/RecordUserService.kt`); код написан заново.
- **cally** (© LyoSU, https://github.com/LyoSU/cally): GNU GPL версии 3. Мысль перебирать источники звука, если открытый источник молчит; код написан заново.
- Только для тестов: JUnit 4 (Eclipse Public License 1.0), org.json (public domain).

## Данные (`app/src/main/assets`)

- **`numplan.bin`** — Российская система и план нумерации, открытые данные Минцифры России (opendata.digital.gov.ru, выгрузка 2026-12-14). Получено и разобрано через https://github.com/MrProLopstar/phoneoperator (коммит edf282c2, лицензия MIT).
- **`phonedb/N01.bin`** — телефоны организаций из OpenStreetMap (выгрузки Geofabrik, 2026-12-17). © участники OpenStreetMap, https://www.openstreetmap.org/copyright. Данные доступны по Open Database License 1.0 (ODbL). Слой N01 — производная база данных и распространяется на тех же условиях ODbL 1.0 (атрибуция и share-alike).
- **`phonedb/N04.bin`** — AllThePlaces (https://www.alltheplaces.xyz/): данные CC0 1.0, код сборщиков MIT.
- **`phonedb/N05.bin`** — Wikidata: структурированные данные CC0 1.0.
- **`phonedb/N11.bin`** — Портал открытых данных Правительства Москвы, https://data.mos.ru: CC BY 4.0. Источник: Портал открытых данных Правительства Москвы.
- **`phonedb/F05.bin`** — список одноразовых номеров iP1SMS, https://github.com/iP1SMS/disposable-phone-numbers: MIT.
- **`phonedb/N06.bin`, `phonedb/N08.bin`** — справочник кредитных организаций и реестры участников финансового рынка Банка России (cbr.ru).
- **`phonedb/N09.bin`** — открытые данные ФССП России (opendata.fssp.gov.ru), без имён сотрудников.
- **`phonedb/N10.bin`** — открытые данные ФНС России (nalog.gov.ru/opendata).
- **`phonedb/N12.bin`** — справочные номера с официальных сайтов ведомств и компаний (список страниц — в манифесте).
  - Для N06, N08, N09, N10 и N12: общедоступная информация (ч. 3 ст. 7 Федерального закона № 149-ФЗ), отдельная лицензия источником не указана.
- **`phonedb/F01.bin`** — оценки номеров из базы YACB / Should I Answer (архив sia.zip, https://yacb.lom.name). Используется; разрешение автора запрошено.
- **`phonedb/N07.bin`** — подписи номеров YACB (featured; https://gitlab.com/xynngh/YetAnotherCallBlocker_data, в репозитории данных лежит текст GPLv3). Используется; разрешение автора запрошено.
- **`phonedb/F02.bin`** — сверка с зеркалом YACB от searayeah/spam-db (код MIT); в этой сборке слой пуст.
- **`phonedb/F04.tsv`** — маски номеров сообщества CallFilter (списки kickspam, sadist, kickstart, nsk54 с форума ru.callfilter.app, взяты из копий web.archive.org). Открытой лицензии на переиздание нет; маски используются без неё. Маска только помечает звонок, звук не выключает.
- Формат YACB разобран собственным кодом по описанию из LibPhoneNumberInfo (AGPL v3); код LibPhoneNumberInfo в репозиторий не входит.
- **`bank_senders.json`** — буквенные имена отправителей SMS банков из https://github.com/velios/sms-formats (папки `*-ru`, `senders.txt`, снимок 2026-12-18, отфильтрован). У исходного репозитория нет лицензии. Используется; разрешение автора запрошено.
- **`bank_official.json`** — собственная подборка общеизвестных банков России по их официальным сайтам и публичным источникам (источник указан у записей).

## Логотипы

Значки в `app/src/main/assets/logos/` — значки сайтов (favicon, иконки веб-манифеста) банков и организаций, уменьшенные до 192×192. Это товарные знаки их владельцев. Они используются только для того, чтобы пользователь узнал отправителя или звонящего. Это не означает, что владельцы знаков связаны с проектом или одобряют его, и на сами значки лицензия GPL этого приложения не распространяется.
