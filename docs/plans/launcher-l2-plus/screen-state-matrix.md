# Матрица экранов × состояний — ТВ-лаунчер `launcher-next/`

> Источник истины финальной приёмки на Mi Box 4 (T-57). Набор экранов — кадры Open Design `openstation-paper-signal` (ТВ 01–48, решение владельца 2026-12-01); поведение — AC `docs/specs/2026-11-30-tv-launcher-rewrite.md` (и AC-2xx `docs/specs/2026-12-01-brain-provider-layer.md`). Включены экраны L1 (T-14…T-17) и всё после.
> Разбор и проверка: `tools/launcher_nav/check_matrix.py` (T-21); прогон: `tools/launcher_nav/matrix_run.py` (T-21). Не менять формат столбцов без правки парсера.

## Как читать

**Кадр** — эталон Open Design: `ТВ NN` или `ТВ NN · <кнопка состояния кадра>`; «нет макета» — экран без кадра (план §Sources of truth); [сверх] — экран из Open Design без AC в спецификации лаунчера.

**Воспроизведение** (через `;`, выполняется слева направо):
- `stub:<preset>` — `daemon_stub.py --preset <preset>` (T-20; `tools/launcher_perf/presets/<preset>.json`); `stub:off` — заглушка остановлена; на Mi Box — `adb reverse tcp:8080 tcp:18081`;
- `udp:<scenario>` — `tools/launcher_perf/scenarios/udp/<scenario>.json`, `--udp-mode adb`;
- `nav:<route>` — маршрут клавиш от главного из `tools/launcher_nav/routes.json`; `keys:<…>` — дополнительные клавиши (`OK`, `OK_LONG`, `OK_HOLD`, `BACK`, `L/R/U/D`, `VOL+`, `PLAY`);
- `alias:<Name>` — `am start -n com.openstation.launcher/.<Name>`; `home-intent` — явный HOME-intent на `MainActivity` (HOME не меняется);
- `cat:<entry>` — запись каталога debug (фейковые данные), открывается способом из `device-access.md` (T-21);
- `shell:<…>` — команда устройства (только тестовый пакет и его каталоги); `wait:<сек>`.

**Автотест**: `R:<Class>` — Compose UI-тест на JVM (Robolectric, OD-7), `U:<Class>` — unit/ViewModel-тест, `S:<script>` — скрипт. Без OD-7 `R:` закрывается `U:` + скриншотом каталога (план §1).

**Mi Box**: `скрин` — `swarm-report/launcher-mibox/<ID>.png` + проверка test tag (и тела запроса в журнале заглушки, где указано «лог»); `—` — только автотест, причина в скобках.

## L1 — главный экран (ТВ 01; T-14, T-27, T-32, T-44, T-47)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| H-01 | ТВ 01 · Готов · играет | Главный | содержимое, трек играет | T-27 · AC-110 | cat:home-playing | R:HomeScreenUiTest, U:NowPlayingMapperTest | скрин |
| H-02 | ТВ 01 · Готов · ничего не играет | Главный | «Ничего не играет» + «Моя волна», начальный фокус «Алиса» | T-14 · AC-110, AC-109 | stub:ready; nav:home | R:HomeScreenUiTest, U:HomeStateHolderTest | скрин |
| H-03 | ТВ 01 · Алиса слушает | Главный | ассистент активен поверх главного, затемнение 0,72 | T-32 · AC-120 | stub:ready; nav:home; udp:assistant-listen | R:AssistantPanelUiTest | скрин |
| H-04 | ТВ 01 · Нет связи | Главный | офлайн демона: баннер «Нет связи со станцией», повтор 5 с | T-14 · AC-110 | stub:off; nav:home | R:HomeScreenUiTest, U:HomeStateHolderTest | скрин |
| H-05 | ТВ 01 · Баннер ремонта misc | Главный | баннер ремонта, «Позже» → `misc/dismiss` | T-44 · AC-130 | stub:misc-popup; nav:home; keys:D,R,OK | R:HomeScreenUiTest, U:MiscBannerPolicyTest | скрин (лог) |
| H-06 | ТВ 01 | Главный | нет погоды — блок скрыт | T-14 · AC-110 | stub:no-weather; nav:home | U:HomeStateHolderTest | скрин |
| H-07 | ТВ 01 | Главный | «Микрофон выключен» и громкость с подписью в верхней строке | T-14 · AC-110, AC-113 | stub:mic-muted; nav:home | R:HomeScreenUiTest | скрин |
| H-08 | ТВ 01 | Главный | нет приложений — плитка «Все приложения» | T-14 · AC-110 | cat:home-no-apps | R:HomeScreenUiTest | скрин |
| H-09 | ТВ 01 | Главный | ряд «Приложения»: закреплённые + последние, ≤ 6 | T-14 · AC-110 | stub:ready; nav:apps-pin-first; home-intent | U:HomeStateHolderTest | скрин |
| H-10 | ТВ 01 | Главный | фокус: возврат с экрана приложений на ту же плитку | T-14 · AC-109 | stub:ready; nav:home-to-apps-and-back | R:HomeScreenUiTest, U:ScreenStackTest | скрин |
| H-11 | ТВ 01 | Главный | появление ряда/баннера не переносит фокус | T-14 · AC-110 | stub:ready; nav:home-apps-row; stub:off; wait:6 | U:HomeStateHolderTest, R:HomeScreenUiTest | скрин |
| H-12 | ТВ 01 · с умным домом (будущее) [сверх] | Главный | ряды «Избранное» и «Сценарии» на фейке | T-47 · AC-131 | cat:home-smart-rows | R:SmartHomeUiTest, U:HomeRowModelSmartTest | скрин |
| H-13 | ТВ 01 | Главный | быстрый доступ: «Музыка», «Приложения», «Таймеры», «Настройки» открывают экраны (заглушек нет) | T-28, T-37, T-43 · AC-110 | stub:ready; nav:quick-access-all | S:walk.py | скрин |
| H-14 | ТВ 01 | Главный | Back ничего не делает; HOME-intent закрывает все слои | T-12 · AC-109 | stub:ready; nav:apps-menu-open; home-intent | U:ScreenStackTest, R:HomeScreenUiTest | скрин |
| H-15 | ТВ 01 | Главный | ассистент активен — Back останавливает (`assistant/stop`) | T-32 · AC-109, AC-120 | stub:ready; udp:assistant-listen; keys:BACK | U:AssistantPanelControllerTest | скрин (лог) |
| H-16 | ТВ 01 · Готов · ничего не играет | Главный | Signal выключен — цифры Manrope 800 | T-11, T-37 · AC-107 | stub:ready; nav:settings-interface-toggle; home-intent | U:SignalNumeralsTest | скрин |

## L1 — приложения и меню (ТВ 07, ТВ 08; T-15)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| A-01 | ТВ 07 · Сетка | Приложения | сетка 6 колонок, начальный фокус на первой плитке | T-15 · AC-111 | stub:ready; nav:apps | R:AppsScreenUiTest, U:AppsStateHolderTest | скрин |
| A-02 | ТВ 07 · Загрузка | Приложения | скелетон | T-15 · AC-111 | cat:apps-loading | R:AppsScreenUiTest | скрин |
| A-03 | ТВ 07 · Пусто | Приложения | «Приложений нет» | T-15 · AC-111 | cat:apps-empty | R:AppsScreenUiTest | скрин |
| A-04 | ТВ 07 · Ошибка | Приложения | ошибка, фокус на «Повторить» | T-15 · AC-111 | cat:apps-error | R:AppsScreenUiTest | скрин |
| A-05 | нет макета | Приложения | режим перемещения с подсказкой «Стрелки — переместить · OK — готово · Назад — отмена» | T-15 · AC-111 | stub:ready; nav:apps; keys:OK_LONG,D,D,OK,R | R:AppsScreenUiTest, U:MoveModeTest | скрин |
| A-06 | ТВ 08 · Открепить (закреплено) | Меню | закреплённое приложение: «Открепить» | T-15 · AC-111 | stub:ready; nav:apps-pin-first; keys:OK_LONG | R:AppMenuUiTest | скрин |
| A-07 | ТВ 08 · Закрепить на главном | Меню | незакреплённое: «Закрепить на главном» | T-15 · AC-111 | stub:ready; nav:apps; keys:OK_LONG | R:AppMenuUiTest | скрин |
| A-08 | ТВ 08 · Фокус на «Удалить» | Меню | фокус на «Удалить» | T-15 · AC-111 | stub:ready; nav:apps-menu-delete | R:AppMenuUiTest | скрин |
| A-09 | ТВ 08 | Меню | Back закрывает меню, фокус на плитке | T-15 · AC-109 | stub:ready; nav:apps; keys:OK_LONG,BACK | R:AppMenuUiTest | скрин |
| A-10 | ТВ 08 | Меню | «О приложении» открывает системные сведения; Back возвращает | T-15 · AC-111 | stub:ready; nav:apps-menu-about; keys:BACK | U:AppsStateHolderTest | скрин |
| A-11 | ТВ 07 | Приложения | «Скрыть» убирает плитку; `POST /api/apps/cache` | T-15 · AC-111 | stub:ready; nav:apps-menu-hide | U:AppsStateHolderTest | скрин (лог) |
| A-12 | ТВ 07 | Приложения | установка/удаление пакета обновляет список | T-15 · AC-111 | — | U:AppsStateHolderTest | — (нельзя ставить посторонние пакеты на Mi Box) |

## L1 — диалоги, общие состояния, дизайн-система, навигация (ТВ 09–11; T-11…T-13, T-17)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| D-01 | ТВ 09 | Диалог | обычный: фокус на безопасном, тело с параметрами операции (удаление приложения) | T-13 · AC-145 | stub:ready; nav:apps-menu-delete; keys:OK | R:ConfirmDialogUiTest, U:ConfirmDialogPolicyTest | скрин |
| D-02 | ТВ 09 | Диалог | Back = отмена, вызова демону нет | T-13 · AC-145 | stub:ready; nav:apps-menu-delete; keys:OK,BACK | U:ConfirmGateTest | скрин (лог: нет `apps/uninstall`) |
| D-03 | ТВ 09 | Диалог | тайм-аут 30 с = отмена | T-13 · AC-145 | stub:ready; nav:apps-menu-delete; keys:OK; wait:31 | U:ConfirmGateTest | скрин (лог) |
| D-04 | ТВ 10 · Фокус на «Отмена» | Диалог с удержанием | готов, «Удерживайте OK» | T-13 · AC-145 | cat:dialog-hold-ready | R:ConfirmDialogUiTest | скрин |
| D-05 | ТВ 10 · Идёт удержание | Диалог с удержанием | кольцо заполняется | T-13 · AC-145 | cat:dialog-hold-progress | R:ConfirmDialogUiTest, U:HoldProgressTest | скрин |
| D-06 | ТВ 10 | Диалог с удержанием | отпускание сбрасывает; автоповтор не считается | T-13 · AC-145 | — | U:HoldProgressTest, R:ConfirmDialogUiTest | — (нужно точное удержание клавиши) |
| P-01 | ТВ 11 | Общие состояния | загрузка — скелетоны, ритм 1,4 с | T-17 · AC-106, AC-113 | cat:pattern-loading | R:StatePatternsUiTest | скрин |
| P-02 | ТВ 11 | Общие состояния | пусто — одно действие | T-17 · AC-106 | cat:pattern-empty | R:StatePatternsUiTest | скрин |
| P-03 | ТВ 11 | Общие состояния | ошибка — код и «Повторить» в фокусе | T-17 · AC-106 | cat:pattern-error | R:StatePatternsUiTest | скрин |
| P-04 | `extraction` §3 | Дизайн-система | индикатор фокуса, кнопки, карточки, «недоступно», токены | T-11, T-12 · AC-107…AC-109 | cat:ds-components | U:ContrastTest, U:MotionTest | скрин |
| N-01 | все кадры | Навигация | все маршруты `routes.json` проходятся клавишами, экран по test tag | T-12, T-52 · AC-109 | stub:ready | S:walk.py | скрин (последний экран каждого маршрута) |
| N-02 | — | Навигация | масштаб анимаций 0 — анимаций нет | T-12 · AC-113 | — | U:MotionTest | — (системная настройка Mi Box не меняется) |

## L1 — заставка (ТВ 05; T-16, T-40)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| S-01 | ТВ 05 · Точечные · слева снизу | Заставка | часы «Точечные», слева снизу (по умолчанию) | T-16 · AC-112 | cat:saver-dots | R:ScreensaverUiTest | скрин |
| S-02 | ТВ 05 · Тонкие · слева сверху | Заставка | «Тонкие», слева сверху | T-16 · AC-112 | cat:saver-thin | R:ScreensaverUiTest | скрин |
| S-03 | ТВ 05 · Моно · по центру | Заставка | «Моно», по центру | T-16 · AC-112 | cat:saver-mono | R:ScreensaverUiTest | скрин |
| S-04 | ТВ 05 · Светлые обои + градиентный скрим | Заставка | скрим 0→0,55 на нижних 40 % | T-16 · AC-112 | cat:saver-light | R:ScreensaverUiTest | скрин |
| S-05 | ТВ 05 · Ночное затемнение | Заставка | ночной слой 0,35 (фейковые часы 23:00) | T-16 · AC-112 | cat:saver-night | U:NightDimTest | скрин |
| S-06 | ТВ 05 · Сдвиг от выгорания ±24 px | Заставка | блок часов смещён | T-16 · AC-112 | cat:saver-shift | U:BurnInShiftTest | скрин |
| S-07 | ТВ 05 | Заставка | запуск по простою (таймер 1 мин) | T-16, T-40 · AC-112 | stub:ready; nav:settings-saver-timer-1; home-intent; wait:65 | U:ScreensaverIdlePolicyTest | скрин |
| S-08 | ТВ 05 | Заставка | ← / → меняют обои | T-16 · AC-112 | stub:ready; nav:settings-saver-show-now; keys:R | U:ScreensaverKeyPolicyTest | скрин |
| S-09 | ТВ 05 | Заставка | любая клавиша закрывает, фокус прежний; громкость не закрывает | T-16 · AC-112 | stub:ready; nav:settings-saver-show-now; keys:VOL+,D | U:ScreensaverKeyPolicyTest | скрин |
| S-10 | ТВ 05 | Заставка | не запускается при открытом диалоге | T-16 · AC-112 | stub:ready; nav:settings-saver-timer-1; nav:apps-menu-delete; keys:OK; wait:65 | U:ScreensaverIdlePolicyTest | скрин (виден диалог) |
| S-11 | ТВ 05 | Заставка | свои обои из `Android/data/.../files/wallpapers/` | T-16 · AC-112 | shell:push-wallpapers; nav:settings-saver-show-now | U:WallpaperValidatorTest | скрин |
| S-12 | ТВ 05 | Заставка | слишком большой/повреждённый файл/ссылка — пропуск | T-16 · AC-112 | — | U:WallpaperValidatorTest, U:WallpaperDecoderTest | — (unit) |

## L2 — плеер, музыка, вход (ТВ 04, ТВ 32; T-23…T-29)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| M-01 | ТВ 04 · Яндекс Музыка | Музыка | вошёл: «Сейчас играет», «Моя волна», «Поиск», «Коллекция» | T-28 · AC-118 | cat:music-yandex | R:MusicScreenUiTest, U:MusicStateHolderTest | скрин |
| M-02 | ТВ 04 · Яндекс Музыка | Музыка | не вошёл — карточка входа | T-28 · AC-118 | stub:ready; nav:music | R:MusicScreenUiTest | скрин |
| M-03 | ТВ 04 | Музыка | «Вход истёк» — карточка «Войти» | T-28 · AC-118 | cat:music-session-expired | R:MusicScreenUiTest | скрин |
| M-04 | ТВ 04 · Spotify | Музыка | Spotify «Ждёт подключения» | T-28 · AC-118 | stub:spotify-idle; nav:music-tab-spotify | R:MusicScreenUiTest | скрин (лог: `music/provider`) |
| M-05 | ТВ 04 · Spotify | Музыка | Spotify «Играет» с данными демона | T-28 · AC-118 | stub:spotify-playing; nav:music-tab-spotify | R:MusicScreenUiTest | скрин |
| M-06 | ТВ 04 · AirPlay | Музыка | AirPlay ждёт / играет | T-28 · AC-118 | stub:airplay-playing; nav:music-tab-airplay | R:MusicScreenUiTest | скрин |
| M-07 | ТВ 04 · Bluetooth | Музыка | Bluetooth ждёт / играет | T-28 · AC-118 | stub:bt-receiver-playing; nav:music-tab-bt | R:MusicScreenUiTest | скрин |
| M-08 | ТВ 04, ТВ 11 | Музыка | список: загрузка | T-28 · AC-118 | cat:music-list-loading | R:MusicScreenUiTest | скрин |
| M-09 | ТВ 04, ТВ 11 | Музыка | список: пусто (коллекция) | T-28 · AC-118 | cat:music-list-empty | R:MusicScreenUiTest | скрин |
| M-10 | ТВ 04, ТВ 11 | Музыка | список: ошибка с «Повторить» | T-28 · AC-118 | cat:music-list-error | R:MusicScreenUiTest | скрин |
| M-11 | ТВ 04 | Музыка | поиск: системная экранная клавиатура открыта | T-28 · AC-118 | cat:music-yandex; keys:D,D,OK | U:MusicStateHolderTest | скрин |
| M-12 | ТВ 04 | Музыка | офлайн демона — паттерн ошибки | T-28 · AC-118 | stub:off; nav:music | R:MusicScreenUiTest | скрин |
| M-13 | нет макета | Главный/Музыка | «Плеер перезапускается» после `kill` `:player`, переподключение | T-27 · AC-114 | stub:ready; nav:home; shell:kill-player | U:PlayerConnectionTest | скрин |
| L-01 | ТВ 32 · Код устройства | Вход | код и адрес | T-29 · AC-118 | cat:login-code | R:LoginScreenUiTest, U:DeviceCodeFlowTest | скрин |
| L-02 | ТВ 32 · Код истёк | Вход | код истёк, новый код | T-29 · AC-118 | cat:login-code-expired | R:LoginScreenUiTest | скрин |
| L-03 | ТВ 32 · Страница: загрузка | Вход (WebView) | загрузка страницы | T-29 · AC-118 | cat:login-web-loading | R:LoginScreenUiTest | скрин |
| L-04 | ТВ 32 · Страница: нет сети | Вход (WebView) | нет сети, «Повторить» | T-29 · AC-118 | cat:login-web-offline | R:LoginScreenUiTest | скрин |
| L-05 | ТВ 32 · Вход истёк | Вход | вход истёк | T-29 · AC-118 | cat:login-session-expired | R:LoginScreenUiTest | скрин |
| L-06 | ТВ 32 | Вход (WebView) | Back — назад по истории, на первой странице закрывает | T-29 · AC-118 | — | U:LoginStateHolderTest | — (нет входа в Яндекс на Mi Box) |
| L-07 | ТВ 32 | Вход (WebView) | чужой домен и адрес с токеном не загружаются | T-29 · AC-118 | — | U:LoginUrlPolicyTest | — (unit) |
| F-01 | — | Процессы | `ps -A` показывает `com.openstation.launcher:player` | T-23 · AC-114 | stub:ready; nav:music; shell:ps-player | U:ProcessGraphTest | скрин (+ вывод `ps` в `results.md`) |
| F-02 | ТВ 01 | Процессы | `kill` UI: `:player` жив, UI за ≤ 2 с показывает состояние | T-27 · AC-114 | stub:ready; shell:kill-ui; alias:MainActivity | U:PlayerConnectionTest | скрин |
| F-03 | — | Процессы | `kill` `:player`: перезапуск, восстановление в паузе | T-23 · AC-114 | stub:ready; shell:kill-player; wait:5; shell:ps-player | U:SnapshotStoreTest | скрин |
| F-04 | — | Плеер | медиаклавиша Play запускает службу | T-23 · AC-114 | shell:force-stop-player; keys:PLAY | U:CommandMappingTest | скрин (+ `ps`) |

## L3 — служба станции, оверлеи (ТВ 02, 27–30, 48; T-31…T-35)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| F-05 | — | Служба станции | UDP 8086 слушается только на `127.0.0.1` | T-31 · AC-124 | stub:ready; shell:udp-listener | S:check_udp_listener.py, U:UdpDispatcherTableTest | скрин (+ вывод в `results.md`) |
| F-06 | — | Служба станции | `launch` открывает пакет по `getLaunchIntentForPackage`, extras игнорируются | T-31 · AC-124 | stub:ready; udp:launch-settings | U:LaunchPolicyTest | скрин |
| F-07 | ТВ 01 | Служба станции | `go_home` → главный (категория HOME) | T-31 · AC-124, AC-143 | stub:ready; nav:apps; udp:go-home | U:UdpDispatcherTableTest | скрин |
| F-08 | ТВ 04 | Служба станции | `launch_music` открывает музыку | T-31 · AC-124 | stub:ready; udp:launch-music | U:UdpDispatcherTableTest | скрин |
| F-09 | ТВ 07 | Служба станции | `refresh_apps` обновляет список | T-31 · AC-124 | stub:ready; nav:apps; udp:refresh-apps | U:UdpDispatcherTableTest | скрин |
| F-10 | — | Служба станции | неизвестная/не-JSON/> 64 КБ датаграмма отброшена, падений нет | T-31 · AC-104, AC-124 | stub:ready; udp:garbage | U:UdpCommandParserTest | скрин (главный без изменений) |
| O-01 | ТВ 02 · Слушаю | Оверлей ассистента | «Слушаю» над лаунчером | T-32 · AC-120 | stub:ready; udp:assistant-listen | R:AssistantPanelUiTest | скрин |
| O-02 | ТВ 02 · Думаю | Оверлей ассистента | «Думаю» | T-32 · AC-120 | stub:ready; udp:assistant-think | R:AssistantPanelUiTest | скрин |
| O-03 | ТВ 02 · Говорю | Оверлей ассистента | «Говорю», реплика и ответ, три строки | T-32 · AC-120 | stub:ready; udp:assistant-speak | R:AssistantPanelUiTest | скрин |
| O-04 | ТВ 02 · Ошибка | Оверлей ассистента | одно сообщение и подсказка | T-32 · AC-120 | stub:ready; udp:assistant-error | R:AssistantPanelUiTest | скрин |
| O-05 | ТВ 27 · Слушаю | Оверлей поверх приложения | «Слушаю», без затемнения, приложение получает ввод | T-32 · AC-120 | stub:ready; shell:appops-overlay-allow; shell:open-tv-settings; udp:assistant-listen | R:AssistantPanelUiTest | скрин |
| O-06 | ТВ 27 · Думаю | Оверлей поверх приложения | «Думаю» | T-32 · AC-120 | stub:ready; shell:open-tv-settings; udp:assistant-think | R:AssistantPanelUiTest | скрин |
| O-07 | ТВ 27 · Говорю | Оверлей поверх приложения | «Говорю» | T-32 · AC-120 | stub:ready; shell:open-tv-settings; udp:assistant-speak | R:AssistantPanelUiTest | скрин |
| O-08 | ТВ 27 · Ошибка | Оверлей поверх приложения | «Ошибка» | T-32 · AC-120 | stub:ready; shell:open-tv-settings; udp:assistant-error | R:AssistantPanelUiTest | скрин |
| O-09 | ТВ 02 | Оверлей ассистента | скрытие через 3 с после покоя, «Ошибка» — 6 с, 30 с без событий | T-32 · AC-120 | stub:ready; udp:assistant-speak-then-idle; wait:4 | U:AssistantPanelControllerTest | скрин (панели нет) |
| O-10 | ТВ 27 | Оверлей поверх приложения | Back уходит приложению, панель не перехватывает ввод | T-32 · AC-120 | stub:ready; shell:open-tv-settings; udp:assistant-listen; keys:D | U:AssistantPanelControllerTest | скрин (фокус в приложении сдвинулся) |
| O-11 | ТВ 27 | Оверлей | кнопка ассистента (`VoiceAssistActivity`) в активном состоянии останавливает | T-32 · AC-120 | stub:ready; udp:assistant-listen; alias:VoiceAssistActivity | U:AssistantPanelControllerTest | скрин (лог: `assistant/stop`) |
| O-12 | ТВ 02 · Говорю | Оверлей ассистента | длинный ответ прокручивается построчно | T-32 · AC-120 | cat:overlay-assistant-long | R:AssistantPanelUiTest | скрин |
| O-13 | ТВ 28 · Погода | Карточка результата | погода, закрытие через 8 с | T-33 · AC-121 | stub:ready; udp:weather-event | R:OverlayCardsUiTest, U:ResultCardControllerTest | скрин |
| O-14 | ТВ 28 · Текстовая | Карточка результата | текстовый результат | T-33 · AC-121 | stub:ready; udp:assistant-text-result | R:OverlayCardsUiTest | скрин |
| O-15 | ТВ 29 · Громкость | OSD | индикатор громкости справа сверху, 1,5 с | T-33 · AC-122 | stub:ready; udp:volume-set-40 | R:OverlayCardsUiTest | скрин |
| O-16 | ТВ 29 · Микрофон выключен | OSD | «Микрофон выключен» | T-33 · AC-122 | stub:mic-muted; udp:mic-muted | R:OverlayCardsUiTest | скрин |
| O-17 | ТВ 29 · Очередь уведомлений | OSD | очередь до 3 (Bluetooth, поиск пульта, сопряжение), по 3 с | T-33 · AC-122 | stub:ready; udp:notify-three | U:NotificationQueueTest | скрин |
| O-18 | ТВ 29 · Просит подтверждение | OSD | «<клиент> просит: <операция>» (платформенный AC-30) | T-33 · AC-122 | cat:overlay-osd-confirm | R:OverlayCardsUiTest, U:LayerPriorityTest | скрин |
| O-19 | ТВ 30 · Будильник | Звонок | будильник: «Стоп» в фокусе, «Отложить» | T-34 · AC-146 | stub:alarm-ringing; nav:home | R:AlarmRingUiTest | скрин |
| O-20 | ТВ 30 · Таймер | Звонок | таймер звонит | T-34 · AC-146 | stub:timer-ringing; nav:home | R:AlarmRingUiTest | скрин |
| O-21 | ТВ 30 | Звонок | Back = «Стоп» → `alarms/stop` | T-34 · AC-146 | stub:alarm-ringing; keys:BACK | U:AlarmRingControllerTest | скрин (лог) |
| O-22 | ТВ 30 | Звонок | «Отложить» → `alarms/snooze`; остановка кнопкой станции закрывает панель | T-34 · AC-146 | stub:alarm-ringing; keys:R,OK; stub:ready | U:AlarmRingControllerTest | скрин (лог) |
| O-23 | ТВ 02 | Нет разрешения на оверлей | ассистент внутри лаунчера без разрешения | T-34 · AC-123 | stub:ready; shell:appops-overlay-default; udp:assistant-listen | U:OverlayFallbackTest | скрин (снимается до выдачи разрешения) |
| O-24 | ТВ 25 · Нет разрешения на оверлей | Настройки · Система | строка-предупреждение | T-34, T-41 · AC-123 | stub:ready; shell:appops-overlay-default; nav:settings-system | R:SystemSectionUiTest | скрин (до выдачи) |
| O-25 | ТВ 48 · Ожидание [сверх] | Запрос подтверждения | `summary`, отсчёт 30 с | T-35 · brain AC-234 | cat:confirm-request-wait | R:ConfirmRequestUiTest | скрин |
| O-26 | ТВ 48 · Очередь [сверх] | Запрос подтверждения | показан один из нескольких | T-35 · brain AC-234 | cat:confirm-request-queue | R:ConfirmRequestUiTest | скрин |
| O-27 | ТВ 48 · Время вышло [сверх] | Запрос подтверждения | истёк | T-35 · brain AC-234 | cat:confirm-request-expired | R:ConfirmRequestUiTest | скрин |
| O-28 | ТВ 48 · Уже подтверждено [сверх] | Запрос подтверждения | подтверждён другим каналом | T-35 · brain AC-234 | cat:confirm-request-done | R:ConfirmRequestUiTest | скрин |

## L4a — настройки (ТВ 13–25, 36, 37; T-37…T-41)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| ST-01 | ТВ 12–25 (шаблон) | Настройки | рейка 360 + содержимое, начальный фокус на первом разделе | T-37 · AC-125 | stub:ready; nav:settings | R:SettingsShellUiTest | скрин |
| ST-02 | ТВ 11 | Настройки | ошибка записи `POST /api/config` — откат и сообщение | T-37 · AC-125 | stub:fail-config; nav:settings-interface-toggle | U:ConfigWriterTest | скрин |
| ST-03 | ТВ 11 | Настройки | офлайн демона — «Нет связи со станцией» + «Повторить» | T-37 · AC-125 | stub:off; nav:settings | R:SettingsShellUiTest | скрин |
| ST-04 | ТВ 21 | Настройки | возврат из системного экрана Wi-Fi — тот же раздел и строка | T-37, T-40 · AC-125 | stub:ready; nav:settings-network-wifi; keys:BACK | U:SettingsNavTest | скрин |
| ST-05 | ТВ 20 · Signal включён | Интерфейс | точечные цифры вкл. | T-37 · AC-107, AC-125 | stub:ready; nav:settings-interface | R:SettingsShellUiTest | скрин |
| ST-06 | ТВ 20 · Signal выключен | Интерфейс | выкл. | T-37 · AC-107 | stub:ready; nav:settings-interface-toggle | U:InterfaceSectionTest | скрин |
| ST-07 | ТВ 17 | Телевизор | HDMI-CEC | T-37 · AC-125 | stub:ready; nav:settings-tv | U:TvSectionTest | скрин |
| ST-08 | ТВ 13 · Голос станции: есть пакеты | Звук | выход, пресеты, громкость, микрофон, «Голос станции» | T-38 · AC-125 | stub:voices-two; nav:settings-sound | R:SoundSectionUiTest, U:VoicePickerTest | скрин |
| ST-09 | ТВ 13 · Один голос: пункт скрыт | Звук | один голос — пункта нет | T-38 · AC-125 | stub:ready; nav:settings-sound | U:VoicePickerTest | скрин |
| ST-10 | ТВ 13 | Звук | `422 voice_unavailable` — откат с сообщением | T-38 · AC-125 | stub:voice-422; nav:settings-sound-voice-pick | U:VoicePickerTest | скрин (лог) |
| ST-11 | ТВ 13 | Звук | «Микрофон: выключен» (`audio.micMuted`) | T-38 · AC-125 | stub:ready; nav:settings-sound-mic-toggle | U:SoundSectionTest | скрин (лог: `config`) |
| ST-12 | ТВ 14 | Свой пресет EQ | ползунки полос, имя, сохранить | T-38 · AC-125 | stub:ready; nav:settings-sound-eq-new | R:EqPresetEditorUiTest, U:EqPresetStoreTest | скрин (лог: `audio/eq`) |
| ST-13 | ТВ 14 | Свой пресет EQ | свой пресет в списке, удаление (встроенный не удаляется) | T-38 · AC-125 | stub:ready; nav:settings-sound-eq-delete | U:EqPresetStoreTest | скрин |
| ST-14 | ТВ 15 · Кольцо и цвет | Подсветка и экран | кольцо и цвет | T-39 · AC-125 | stub:ready; nav:settings-light | R:LightSectionUiTest | скрин |
| ST-15 | ТВ 15 · LED-экран и таймер | Подсветка и экран | LED-матрица и таймер | T-39 · AC-125 | stub:ready; nav:settings-light-screen | R:LightSectionUiTest | скрин |
| ST-16 | ТВ 16 · Раздел | Пульт и кнопки | сопряжение, найти, забыть, жесты, вслепую, двойное нажатие | T-39 · AC-125 | stub:ready; nav:settings-remote | R:RemoteSectionUiTest | скрин |
| ST-17 | ТВ 16 · Диалог «Забыть пульт» | Пульт и кнопки | обычный диалог | T-39 · AC-145 | stub:ready; nav:settings-remote-forget | R:RemoteSectionUiTest | скрин |
| ST-18 | ТВ 37 · Настройка [сверх] | Время двойного нажатия | настройка | T-39 · AC-131 | cat:dtap-set | R:DoubleTapUiTest | скрин |
| ST-19 | ТВ 37 · Проверка [сверх] | Время двойного нажатия | проверка | T-39 · AC-131 | cat:dtap-test | R:DoubleTapUiTest | скрин |
| ST-20 | ТВ 18 | Заставка и обои · показ | таймер, «Показать сейчас», часы, слои, затемнение | T-40 · AC-112, AC-125 | stub:ready; nav:settings-saver | R:SaverSectionUiTest | скрин |
| ST-21 | ТВ 19 | Заставка и обои · обои | встроенные и свои обои | T-40 · AC-112 | shell:push-wallpapers; nav:settings-walls | R:SaverSectionUiTest | скрин |
| ST-22 | нет макета | Заставка и обои · импорт | «Накопитель не подключён» | T-40 · AC-125 | stub:ready; nav:settings-walls-import | U:StorageImportTest | скрин |
| ST-23 | ТВ 19 | Заставка и обои · импорт | импорт с накопителя (копирование с ограничениями) | T-40 · AC-125 | cat:walls-import-found | U:StorageImportTest | скрин |
| ST-24 | ТВ 21 · Раздел | Сеть | Wi-Fi, Bluetooth, DNS, колонка | T-40 · AC-125 | stub:ready; nav:settings-network | R:NetworkSectionUiTest | скрин |
| ST-25 | ТВ 21 · Идёт поиск пары | Сеть | колонка в режиме поиска пары, отсчёт | T-40 · AC-125 | stub:bt-pairing; nav:settings-network | U:NetworkSectionTest | скрин (лог: `bluetooth/toggle`) |
| ST-26 | ТВ 21 | Сеть | DNS — диалог `local_admin` перед записью | T-40 · AC-145 | stub:ready; nav:settings-network-dns | U:NetworkSectionTest | скрин |
| ST-27 | ТВ 22 · Wyoming выключен | Интеграции | MQTT, Home Assistant, Wyoming выкл. | T-40 · AC-125 | stub:ready; nav:settings-integrations | R:IntegrationsSectionUiTest | скрин |
| ST-28 | ТВ 22 · Wyoming включён | Интеграции | Wyoming вкл. | T-40 · AC-125 | stub:wyoming-on; nav:settings-integrations | U:IntegrationsSectionTest | скрин |
| ST-29 | ТВ 22 | Интеграции | ввод значения экранной клавиатурой | T-40 · AC-125 | stub:ready; nav:settings-integrations-mqtt-host | U:IntegrationsSectionTest | скрин |
| ST-30 | ТВ 23 · Есть скрытые | Приложения | скрытые с возвратом | T-40 · AC-125 | stub:ready; nav:apps-menu-hide; nav:settings-apps | R:HiddenAppsSectionUiTest | скрин |
| ST-31 | ТВ 23 · Скрытых нет | Приложения | пусто | T-40 · AC-125 | stub:ready; nav:settings-apps | R:HiddenAppsSectionUiTest | скрин |
| ST-32 | ТВ 23 · Загрузка / Ошибка | Приложения | загрузка, ошибка с «Повторить» | T-40 · AC-125 | cat:settings-apps-loading; cat:settings-apps-error | R:HiddenAppsSectionUiTest | скрин (2 файла: `ST-32a`, `ST-32b`) |
| ST-33 | ТВ 24 | Безопасность | уведомление, «Подключённые устройства» | T-41 · AC-125 | stub:ready; nav:settings-security | R:SecuritySectionUiTest | скрин |
| ST-34 | ТВ 36 · Список [сверх] | Подключённые устройства | список | T-41 · AC-131 | cat:devices-list | R:ConnectedDevicesUiTest | скрин |
| ST-35 | ТВ 36 · Загрузка [сверх] | Подключённые устройства | загрузка | T-41 · AC-131 | cat:devices-loading | R:ConnectedDevicesUiTest | скрин |
| ST-36 | ТВ 36 · Пусто [сверх] | Подключённые устройства | пусто | T-41 · AC-131 | cat:devices-empty | R:ConnectedDevicesUiTest | скрин |
| ST-37 | ТВ 36 · Ошибка [сверх] | Подключённые устройства | ошибка | T-41 · AC-131 | cat:devices-error | R:ConnectedDevicesUiTest | скрин |
| ST-38 | ТВ 36 · Отзыв: диалог [сверх] | Подключённые устройства | диалог отзыва | T-41 · AC-131 | cat:devices-revoke | R:ConnectedDevicesUiTest | скрин |
| ST-39 | ТВ 36 · Отзыв: удержание [сверх] | Подключённые устройства | удержание | T-41 · AC-131 | cat:devices-revoke-hold | R:ConnectedDevicesUiTest | скрин |
| ST-40 | ТВ 25 · Обзор | Система | версия, обновление, ADB, мастер, ремонт misc, Android | T-41 · AC-125 | stub:ready; nav:settings-system | R:SystemSectionUiTest | скрин |
| ST-41 | ТВ 25 · ADB: подтвердите | Система | 428 «Подтвердите двойным нажатием кнопки» | T-41 · AC-128 | stub:adb-428; nav:settings-system-adb; keys:OK | U:WifiAdbControllerTest | скрин (лог) |
| ST-42 | ТВ 25 · ADB: отказ | Система | отказ на станции | T-41 · AC-128 | stub:adb-refused; nav:settings-system-adb; keys:OK | U:WifiAdbControllerTest | скрин |
| ST-43 | ТВ 25 · ADB: тайм-аут | Система | тайм-аут | T-41 · AC-128 | stub:adb-timeout; nav:settings-system-adb; keys:OK | U:WifiAdbControllerTest | скрин |
| ST-44 | ТВ 25 · ADB: уже выполняется | Система | 409 «Уже ждём подтверждения другой операции» | T-41 · AC-128 | stub:adb-409; nav:settings-system-adb; keys:OK | U:WifiAdbControllerTest | скрин |
| ST-45 | ТВ 25 · ADB: слишком часто | Система | 429 «Повторите позже» | T-41 · AC-128 | stub:adb-429; nav:settings-system-adb; keys:OK | U:WifiAdbControllerTest | скрин |

## L4a — обновление, таймеры, пульт (ТВ 31, 33–35; T-42…T-44)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| U-01 | ТВ 34 · Проверка | Обновление | проверка | T-42 · AC-128 | stub:ota-checking; nav:settings-system-update | R:UpdateScreenUiTest | скрин |
| U-02 | ТВ 34 · Доступно | Обновление | доступно → диалог AC-145 | T-42 · AC-128 | stub:ota-available; nav:settings-system-update | R:UpdateScreenUiTest | скрин |
| U-03 | ТВ 34 · Нет сети | Обновление | нет сети | T-42 · AC-128 | stub:ota-offline; nav:settings-system-update | R:UpdateScreenUiTest | скрин |
| U-04 | ТВ 34 · Загрузка | Обновление | загрузка с прогрессом | T-42 · AC-128 | stub:ota-download; nav:settings-system-update | R:UpdateScreenUiTest | скрин |
| U-05 | ТВ 34 · Ошибка загрузки | Обновление | ошибка, «Повторить» | T-42 · AC-128 | stub:ota-dlerr; nav:settings-system-update | R:UpdateScreenUiTest | скрин |
| U-06 | ТВ 34 · Установка | Обновление | «Не выключайте станцию», Back не действует | T-42 · AC-128 | stub:ota-install; nav:settings-system-update; keys:BACK | R:UpdateScreenUiTest, U:UpdateStateHolderTest | скрин |
| U-07 | ТВ 34 · Установлено | Обновление | «Обновление установлено» | T-42 · AC-128 | stub:ota-done; nav:settings-system-update | R:UpdateScreenUiTest | скрин |
| U-08 | ТВ 34 · Ошибка подписи | Обновление | `INSTALL_FAILED_UPDATE_INCOMPATIBLE` — текст AC-128 | T-42 · AC-128, AC-140 | stub:ota-sig; nav:settings-system-update | U:InstallErrorMapperTest | скрин |
| U-09 | ТВ 35 · Экран «Обновлено» | Обновлено | версия, «Что нового»; закрытие → `setup/dismiss_ota_wizard` | T-42 · AC-128 | stub:ota-updated; nav:home | R:UpdatedScreenUiTest | скрин (лог) |
| U-10 | ТВ 35 · Уведомление о безопасности | Безопасность | уведомление после обновления (`ui.lastRunVersion`) | T-42 · AC-128 | cat:security-notice | U:SecurityNoticePolicyTest | скрин |
| TM-01 | ТВ 31 · Список | Таймеры | таймеры и будильники | T-43 · AC-127 | stub:timers-some; nav:timers | R:TimersScreenUiTest | скрин |
| TM-02 | ТВ 31 · Загрузка | Таймеры | загрузка | T-43 · AC-127 | stub:timers-slow; nav:timers | R:TimersScreenUiTest | скрин |
| TM-03 | ТВ 31 · Пусто | Таймеры | пусто | T-43 · AC-127 | stub:ready; nav:timers | R:TimersScreenUiTest | скрин |
| TM-04 | ТВ 31 · Ошибка | Таймеры | ошибка, «Повторить» | T-43 · AC-127 | stub:off; nav:timers | R:TimersScreenUiTest | скрин |
| TM-05 | ТВ 31 · Новый таймер | Таймеры | создание таймера → `POST /api/timers` | T-43 · AC-127 | stub:ready; nav:timers-new-timer | U:TimersStateHolderTest | скрин (лог) |
| TM-06 | ТВ 31 · Новый будильник | Таймеры | создание будильника → `POST /api/alarms` | T-43 · AC-127 | stub:ready; nav:timers-new-alarm | U:TimersStateHolderTest | скрин (лог) |
| TM-07 | ТВ 31 · Отмена таймера | Таймеры | диалог отмены → `timers/cancel` | T-43 · AC-127 | stub:timers-some; nav:timers-cancel-first | U:TimersStateHolderTest | скрин (лог) |
| TM-08 | ТВ 31 | Таймеры | откат при ошибке создания | T-43 · AC-127 | stub:fail-timers; nav:timers-new-timer | U:TimersStateHolderTest | скрин |
| R-01 | ТВ 33 · Поиск | Сопряжение пульта | поиск | T-44 · AC-130 | stub:ready; nav:settings-remote-pair | R:RemotePairingUiTest | скрин |
| R-02 | ТВ 33 · Не найден | Сопряжение пульта | «Пульт не найден», «Повторить» | T-44 · AC-130 | stub:ready; nav:settings-remote-pair; wait:35 | R:RemotePairingUiTest, U:RemotePairingStateHolderTest | скрин (реальный BLE-поиск без пульта) |
| R-03 | ТВ 33 · Успех | Сопряжение пульта | успех | T-44 · AC-130 | cat:remote-pair-ok | R:RemotePairingUiTest | скрин |
| R-04 | ТВ 33 · Ошибка | Сопряжение пульта | ошибка | T-44 · AC-130 | cat:remote-pair-error | R:RemotePairingUiTest | скрин |
| R-05 | ТВ 33 · Поиск | Сопряжение пульта | открыт командой демона `setup_remote` без пульта | T-31, T-44 · AC-130 | stub:ready; udp:setup-remote | U:UdpDispatcherTableTest | скрин |
| R-06 | ТВ 33 · Поиск | Сопряжение пульта | открыт алиасом `.RemoteSetupActivity` | T-44 · AC-141 | stub:ready; alias:RemoteSetupActivity | U:IntentRouterTest | скрин |

## L4a — ремонт misc (нет макета; T-45, T-46)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| X-01 | нет макета (ТВ 10/11) | Ремонт misc | чип известен: выбор ревизии, подписи `rev35f` / `rev375f` | T-45, T-46 · AC-150 | stub:misc-intel; nav:settings-system-misc | R:MiscRepairUiTest, U:MiscRepairLabelsTest | скрин |
| X-02 | нет макета | Ремонт misc | создание копии (прогресс) | T-45, T-46 · AC-148 | stub:misc-backup-slow; nav:settings-system-misc-next | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-03 | нет макета | Ремонт misc | `misc_backup_failed` — «Не удалось создать копию», «Повторить» | T-45, T-46 · AC-148 | stub:misc-backup-failed; nav:settings-system-misc-next | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-04 | нет макета | Ремонт misc | ожидание выгрузки, «Далее» неактивна | T-45, T-46 · AC-148 | stub:misc-backup-waiting; nav:settings-system-misc-next | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-05 | нет макета | Ремонт misc | «Копия сохранена», «Далее» активна | T-45, T-46 · AC-148 | stub:misc-backup-exported; nav:settings-system-misc-next | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-06 | ТВ 10 | Ремонт misc | совпадение: одно удержание, тело без `overrideMismatch` | T-45, T-46 · AC-147 | cat:misc-hold-match | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-07 | нет макета | Ремонт misc | несовпадение: предупреждение AC-147, фокус «Отмена» | T-45, T-46 · AC-147 | stub:misc-intel; nav:settings-system-misc-pick-00053 | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-08 | нет макета | Ремонт misc | второе удержание → `overrideMismatch:true`; отпускание/Back — запроса нет | T-45, T-46 · AC-147 | — | R:MiscRepairUiTest, U:MiscRepairViewModelTest | — (нужно точное удержание; запись не выполняется на Mi Box) |
| X-09 | нет макета | Ремонт misc | `409 misc_revision_mismatch` → предупреждение с актуальными значениями | T-45, T-46 · AC-147 | cat:misc-409-mismatch | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-10 | нет макета | Ремонт misc | «Записать без сохранения копии»: предупреждение + удержание → `overrideNoBackupExport:true` | T-45, T-46 · AC-148 | stub:misc-backup-waiting; nav:settings-system-misc-skip-backup | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-11 | нет макета | Ремонт misc | чип не определён: статус и инструкция, нет записи и выбора ревизии | T-45, T-46 · AC-149 | stub:misc-unknown; nav:settings-system-misc | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-12 | нет макета | Ремонт misc | «Дополнительно» → предупреждение → путь копии и несовпадения | T-45, T-46 · AC-149 | stub:misc-unknown; nav:settings-system-misc-advanced | R:MiscRepairUiTest, U:MiscRepairViewModelTest | скрин |
| X-13 | нет макета | Ремонт misc | результат записи: успех / ошибка демона | T-45, T-46 · AC-130 | cat:misc-result-ok; cat:misc-result-error | R:MiscRepairUiTest | скрин (`X-13a`, `X-13b`) |

## L4a — экраны платформы и умного дома в каталоге (ТВ 03, ТВ 06; T-47)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| C-01 | ТВ 06 [сверх] | Код сопряжения | Doto 240, «123 456», без QR | T-47 · AC-131 | cat:pcode | R:PairingCodeUiTest, U:PairingCodeFormatTest | скрин |
| C-02 | ТВ 03 [сверх] | Умный дом | экран на фейковых данных | T-47 · AC-131 | cat:smart-home | R:SmartHomeUiTest | скрин |
| C-03 | ТВ 03 [сверх] | Умный дом | release: экран недостижим из навигации | T-47 · AC-131 | — | S:check_dex.py | — (проверка release-APK) |

## L4a — «Ассистент» (ТВ 12, 38–47; T-48…T-50) [сверх минимума AC-125, по brain AC-225]

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| AS-01 | ТВ 12 · Работает | Ассистент · обзор | работает | T-48 · AC-125, AC-225 | stub:brain-ok; nav:settings-assistant | R:AssistantOverviewUiTest, U:AssistantOverviewStateTest | скрин |
| AS-02 | ТВ 12 · Лимит включён | Ассистент · обзор | лимит включён | T-48 · AC-225 | stub:brain-limit; nav:settings-assistant | R:AssistantOverviewUiTest | скрин |
| AS-03 | ТВ 12 · Отвечает запасной | Ассистент · обзор | запасной профиль | T-48 · AC-225 | stub:brain-fallback; nav:settings-assistant | R:AssistantOverviewUiTest | скрин |
| AS-04 | ТВ 12 · Недоступен | Ассистент · обзор | недоступен | T-48 · AC-225 | stub:brain-down; nav:settings-assistant | R:AssistantOverviewUiTest | скрин |
| AS-05 | ТВ 12 · Проверка | Ассистент · обзор | идёт проверка | T-48 · AC-225 | stub:brain-checking; nav:settings-assistant | R:AssistantOverviewUiTest | скрин |
| AS-06 | ТВ 12 · Нет сети | Ассистент · обзор | нет сети у станции | T-48 · AC-225 | stub:brain-offline; nav:settings-assistant | R:AssistantOverviewUiTest | скрин |
| AS-07 | ТВ 12 · Не настроен | Ассистент · обзор | не настроен (ключа нет) | T-48 · AC-125, AC-225 | stub:brain-empty; nav:settings-assistant | R:AssistantOverviewUiTest | скрин |
| AS-08 | ТВ 12 · Загрузка | Ассистент · обзор | загрузка | T-48 · AC-225 | stub:brain-slow; nav:settings-assistant | R:AssistantOverviewUiTest | скрин |
| AS-09 | ТВ 38 · Список | Ассистент · сервисы | список | T-49 · AC-225 | stub:brain-ok; nav:settings-assistant-services | R:ServicesUiTest, U:ServicesStateTest | скрин |
| AS-10 | ТВ 38 · Загрузка | Ассистент · сервисы | загрузка | T-49 · AC-225 | stub:brain-slow; nav:settings-assistant-services | R:ServicesUiTest | скрин |
| AS-11 | ТВ 38 · Ошибка | Ассистент · сервисы | ошибка | T-49 · AC-225 | stub:brain-error; nav:settings-assistant-services | R:ServicesUiTest | скрин |
| AS-12 | ТВ 38 · Пусто | Ассистент · сервисы | пусто | T-49 · AC-225 | stub:brain-empty; nav:settings-assistant-services | R:ServicesUiTest | скрин |
| AS-13 | ТВ 38 · Удаление | Ассистент · сервисы | диалог удаления | T-49 · AC-225 | stub:brain-ok; nav:settings-assistant-services-delete | R:ServicesUiTest | скрин |
| AS-14 | ТВ 39 · 1 · Шаблон | Добавить сервис | шаблон | T-49 · AC-221, AC-225 | stub:brain-ok; nav:settings-assistant-add | R:AddServiceUiTest, U:AddServiceStateTest | скрин |
| AS-15 | ТВ 39 · 2 · Адрес https | Добавить сервис | адрес https | T-49 · AC-221 | cat:add-service-url-https | R:AddServiceUiTest | скрин |
| AS-16 | ТВ 39 · 2 · Адрес http (LAN) | Добавить сервис | http в LAN, предупреждение «Соединение без шифрования…» | T-49 · AC-221 | cat:add-service-url-lan | R:AddServiceUiTest | скрин |
| AS-17 | ТВ 39 · 2 · insecure_url | Добавить сервис | `422 insecure_url` | T-49 · AC-221 | stub:brain-insecure-url; cat:add-service-url-public-http | U:AddServiceStateTest | скрин |
| AS-18 | ТВ 39 · 3 · Протоколы | Добавить сервис | протоколы | T-49 · AC-225 | cat:add-service-protocols | R:AddServiceUiTest | скрин |
| AS-19 | ТВ 39 · 4 · Ключ | Добавить сервис | ключ (экранная клавиатура), не показывается после сохранения | T-49 · AC-222 | cat:add-service-key | R:AddServiceUiTest, U:ApiKeyFieldTest | скрин |
| AS-20 | ТВ 39 · 5 · Подтверждение | Добавить сервис | `local_admin` + step-up с `host:port` | T-49 · AC-222, AC-145 | stub:brain-stepup; cat:add-service-confirm | U:AddServiceStateTest | скрин |
| AS-21 | ТВ 39 · 6 · Проверка | Добавить сервис | проверка | T-49 · AC-225 | cat:add-service-checking | R:AddServiceUiTest | скрин |
| AS-22 | ТВ 39 · 6 · Итог | Добавить сервис | итог | T-49 · AC-225 | cat:add-service-done | R:AddServiceUiTest | скрин |
| AS-23 | ТВ 39 · 6 · Нет инструментов | Добавить сервис | нет инструментов | T-49 · AC-225 | cat:add-service-nocap | R:AddServiceUiTest | скрин |
| AS-24 | ТВ 39 · 6 · Ошибка ключа | Добавить сервис | ошибка ключа | T-49 · AC-225 | cat:add-service-key-error | R:AddServiceUiTest | скрин |
| AS-25 | ТВ 40 · Список | Выбор модели | список | T-49 · AC-225 | stub:brain-ok; nav:settings-assistant-model | R:ModelPickerUiTest, U:ModelPickerStateTest | скрин |
| AS-26 | ТВ 40 · Загрузка | Выбор модели | загрузка | T-49 · AC-225 | stub:brain-slow; nav:settings-assistant-model | R:ModelPickerUiTest | скрин |
| AS-27 | ТВ 40 · Ошибка | Выбор модели | ошибка | T-49 · AC-225 | stub:brain-error; nav:settings-assistant-model | R:ModelPickerUiTest | скрин |
| AS-28 | ТВ 40 · Пусто | Выбор модели | пусто | T-49 · AC-225 | stub:brain-models-empty; nav:settings-assistant-model | R:ModelPickerUiTest | скрин |
| AS-29 | ТВ 40 · Ввод id | Выбор модели | ручной ввод id | T-49 · AC-225 | stub:brain-ok; nav:settings-assistant-model-manual | R:ModelPickerUiTest | скрин |
| AS-30 | ТВ 41 · Список | Профили | список | T-50 · AC-225 | stub:brain-ok; nav:settings-assistant-profiles | R:ProfilesUiTest | скрин |
| AS-31 | ТВ 41 · Загрузка | Профили | загрузка | T-50 · AC-225 | stub:brain-slow; nav:settings-assistant-profiles | R:ProfilesUiTest | скрин |
| AS-32 | ТВ 41 · Ошибка | Профили | ошибка | T-50 · AC-225 | stub:brain-error; nav:settings-assistant-profiles | R:ProfilesUiTest | скрин |
| AS-33 | ТВ 41 · Пусто | Профили | пусто | T-50 · AC-225 | stub:brain-empty; nav:settings-assistant-profiles | R:ProfilesUiTest | скрин |
| AS-34 | ТВ 42 · Раздельная схема | Редактор профиля | STT + LLM + TTS | T-50 · AC-225 | stub:brain-ok; nav:settings-assistant-profile-edit | R:ProfileEditorUiTest | скрин |
| AS-35 | ТВ 42 · Голос облачный | Редактор профиля | облачный голос | T-50 · AC-225 | cat:profile-edit-cloud | R:ProfileEditorUiTest | скрин |
| AS-36 | ТВ 42 · Голос в голос | Редактор профиля | realtime | T-50 · AC-225 | cat:profile-edit-realtime | R:ProfileEditorUiTest | скрин |
| AS-37 | ТВ 42 · Предупреждения | Редактор профиля | предупреждения | T-50 · AC-225 | cat:profile-edit-warn | R:ProfileEditorUiTest | скрин |
| AS-38 | ТВ 43 · Команды | Инструменты и права | список команд | T-50 · AC-225 | stub:brain-ok; nav:settings-assistant-tools | R:ToolsUiTest | скрин |
| AS-39 | ТВ 43 · Снять пометку | Инструменты и права | снять пометку — `local_admin` + подтверждение | T-50 · AC-235 | cat:tools-unmark | R:ToolsUiTest | скрин |
| AS-40 | ТВ 43 · Выключить инструмент | Инструменты и права | выключение инструмента | T-50 · AC-225 | cat:tools-disable | R:ToolsUiTest | скрин |
| AS-41 | ТВ 43 · Загрузка | Инструменты и права | загрузка | T-50 · AC-225 | stub:brain-slow; nav:settings-assistant-tools | R:ToolsUiTest | скрин |
| AS-42 | ТВ 43 · Ошибка | Инструменты и права | ошибка | T-50 · AC-225 | stub:brain-error; nav:settings-assistant-tools | R:ToolsUiTest | скрин |
| AS-43 | ТВ 44 · Устройства | Пометки критичности | устройства | T-50 · AC-235 | stub:brain-ok; nav:settings-assistant-critical | R:CriticalMarksUiTest | скрин |
| AS-44 | ТВ 44 · Снять с замка | Пометки критичности | снять пометку с замка (подтверждение) | T-50 · AC-235 | cat:critical-unlock | R:CriticalMarksUiTest | скрин |
| AS-45 | ТВ 44 · Журнал изменений | Пометки критичности | журнал | T-50 · AC-235 | cat:critical-log | R:CriticalMarksUiTest | скрин |
| AS-46 | ТВ 44 · Хаба нет | Пометки критичности | хаба нет | T-50 · AC-235 | stub:brain-nohub; nav:settings-assistant-critical | R:CriticalMarksUiTest | скрин |
| AS-47 | ТВ 45 · Лимит выключен | Расход и лимит | лимит выкл. | T-50 · AC-225 | stub:brain-ok; nav:settings-assistant-usage | R:UsageUiTest | скрин |
| AS-48 | ТВ 45 · Лимит 80 % | Расход и лимит | 80 % лимита | T-50 · AC-225 | stub:brain-limit; nav:settings-assistant-usage | R:UsageUiTest | скрин |
| AS-49 | ТВ 45 · Аномальный расход | Расход и лимит | аномалия | T-50 · AC-225 | stub:brain-anomaly; nav:settings-assistant-usage | R:UsageUiTest | скрин |
| AS-50 | ТВ 45 · Загрузка | Расход и лимит | загрузка | T-50 · AC-225 | stub:brain-slow; nav:settings-assistant-usage | R:UsageUiTest | скрин |
| AS-51 | ТВ 45 · Ошибка | Расход и лимит | ошибка | T-50 · AC-225 | stub:brain-error; nav:settings-assistant-usage | R:UsageUiTest | скрин |
| AS-52 | ТВ 45 · Нет данных | Расход и лимит | нет данных | T-50 · AC-225 | stub:brain-empty; nav:settings-assistant-usage | R:UsageUiTest | скрин |
| AS-53 | ТВ 46 · Ввод | Проверка ассистента | ввод фразы | T-48 · AC-125, AC-225 | stub:brain-ok; nav:settings-assistant-check | R:AssistantCheckUiTest, U:AssistantCheckStateTest | скрин |
| AS-54 | ТВ 46 · Идёт запрос | Проверка ассистента | идёт запрос | T-48 · AC-225 | stub:brain-check-slow; nav:settings-assistant-check-run | R:AssistantCheckUiTest | скрин |
| AS-55 | ТВ 46 · Ответ | Проверка ассистента | ответ | T-48 · AC-225 | stub:brain-ok; nav:settings-assistant-check-run | R:AssistantCheckUiTest | скрин |
| AS-56 | ТВ 46 · Ответил запасной | Проверка ассистента | ответил запасной | T-48 · AC-225 | stub:brain-fallback; nav:settings-assistant-check-run | R:AssistantCheckUiTest | скрин |
| AS-57 | ТВ 46 · Ошибка | Проверка ассистента | ошибка по `error.code` | T-48 · AC-223 | stub:brain-check-error; nav:settings-assistant-check-run | U:AssistantCheckStateTest | скрин |
| AS-58 | ТВ 47 · Раздел | Быстрые команды и комната | раздел | T-50 · AC-231, AC-232 | stub:brain-ok; nav:settings-assistant-fast | R:FastCommandsUiTest | скрин |
| AS-59 | ТВ 47 · Выбор комнаты | Быстрые команды и комната | выбор `station.room` | T-50 · AC-232 | stub:brain-ok; nav:settings-assistant-room | R:FastCommandsUiTest | скрин (лог: `config`) |
| AS-60 | ТВ 47 · Хаба нет | Быстрые команды и комната | хаба нет | T-50 · AC-232 | stub:brain-nohub; nav:settings-assistant-fast | R:FastCommandsUiTest | скрин |

## L4b — мастер настройки (ТВ 26; T-51)

| ID | Кадр | Экран | Состояние | Задача · AC | Воспроизведение | Автотест | Mi Box |
|---|---|---|---|---|---|---|---|
| W-01 | ТВ 26 · 1 · Пульт: поиск | Мастер | поиск пульта, фокус «Пропустить», «Далее» неактивна | T-51 · AC-126 | stub:wizard-fresh; alias:MainActivity | R:WizardUiTest, U:WizardStateHolderTest | скрин |
| W-02 | ТВ 26 · 1 · Пульт: сопряжён | Мастер | пульт сопряжён, «Далее» активна | T-51 · AC-126 | cat:wizard-remote-ok | R:WizardUiTest | скрин |
| W-03 | ТВ 26 · 2 · Сеть | Мастер | сеть | T-51 · AC-126 | stub:wizard-fresh; nav:wizard-skip-1 | R:WizardUiTest | скрин |
| W-04 | ТВ 26 · 2 · Сеть: ошибка | Мастер | ошибка, «Повторить» | T-51 · AC-126 | stub:wizard-net-error; nav:wizard-skip-1 | R:WizardUiTest | скрин |
| W-05 | ТВ 26 · 3 · Обновление: проверка | Мастер | проверка обновления | T-51 · AC-126 | stub:wizard-ota-checking; nav:wizard-to-3 | R:WizardUiTest | скрин |
| W-06 | ТВ 26 · 3 · Обновление | Мастер | результат проверки | T-51 · AC-126 | stub:wizard-ota-available; nav:wizard-to-3 | R:WizardUiTest | скрин |
| W-07 | ТВ 26 · 4 · Яндекс Музыка | Мастер | вход в Яндекс Музыку (код) | T-51 · AC-126 | stub:wizard-fresh; nav:wizard-to-4 | R:WizardUiTest | скрин |
| W-08 | ТВ 26 · 4 · Вход выполнен | Мастер | вошёл | T-51 · AC-126 | cat:wizard-yandex-ok | R:WizardUiTest | скрин |
| W-09 | ТВ 26 · 5 · Ассистент | Мастер | «Настроить позже: Настройки → Ассистент», «Без ключа ассистент не будет отвечать» | T-51 · AC-126 | stub:wizard-fresh; nav:wizard-to-5 | R:WizardUiTest | скрин |
| W-10 | ТВ 26 · 6 · Комната | Мастер | выбор комнаты станции | T-51 · AC-126, AC-232 | stub:wizard-fresh; nav:wizard-to-6 | R:WizardUiTest | скрин |
| W-11 | ТВ 26 · 7 · Веб-пульт | Мастер | «Веб-пульт в сети отключён», `remote_moved_to_app`, «Настроить позже» | T-51 · AC-126 | stub:wizard-fresh; nav:wizard-to-7 | R:WizardUiTest | скрин |
| W-12 | ТВ 26 · 8 · Готово | Мастер | готово → `POST /api/setup/complete` | T-51 · AC-126 | stub:wizard-fresh; nav:wizard-to-8; keys:OK | U:WizardStateHolderTest | скрин (лог) |
| W-13 | ТВ 26 | Мастер | прерванный мастер продолжается с того же шага | T-51 · AC-126 | stub:wizard-fresh; nav:wizard-to-5; shell:force-stop; alias:MainActivity | U:WizardProgressStoreTest | скрин |
| W-14 | ТВ 26 | Мастер | Back — предыдущий шаг | T-51 · AC-126 | stub:wizard-fresh; nav:wizard-to-3; keys:BACK | R:WizardUiTest | скрин |

## Сводка

| Группа | Строк | Из них «Mi Box: —» |
|---|---|---|
| Главный (H) | 16 | 0 |
| Приложения и меню (A) | 12 | 1 |
| Диалоги, состояния, навигация (D, P, N) | 12 | 2 |
| Заставка (S) | 12 | 1 |
| Плеер, музыка, вход, процессы (M, L, F-01…F-04) | 24 | 2 |
| Служба станции, оверлеи (F-05…F-10, O) | 34 | 0 |
| Настройки (ST) | 45 | 0 |
| Обновление, таймеры, пульт (U, TM, R) | 24 | 0 |
| Ремонт misc (X) | 13 | 1 |
| Каталог платформы и умного дома (C) | 3 | 1 |
| Ассистент (AS) | 60 | 0 |
| Мастер (W) | 14 | 0 |
| **Итого** | **269** | **8** |

Покрытие кадров Open Design: ТВ 01 (+ «с умным домом»), 02–48 — каждый встречается хотя бы в одной строке (проверяет `check_matrix.py`). Кадры «Обратная связь железа» — не экраны ТВ, вне матрицы.
