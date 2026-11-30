---
type: spec
slug: brain-provider-layer
date: 2026-12-01
status: draft
revision: 3 (решения владельца 2026-12-01 по подтверждению в приложении и пометкам критичности внесены; ждёт ревью владельца)
platform: [android, cli]
surfaces: [api, background-job, ui]
risk_areas: [auth, pii, cost, audio, network]
non_functional:
  latency: "раздельная схема: от конца фразы до первого звука ответа p50 ≤ 2.5 с, p95 ≤ 4 с при облачных STT/LLM/TTS (HW-B2); realtime-профиль — не хуже текущего Gemini Live (baseline AC-201)"
  memory: "рост RSS демона от слоя провайдеров ≤ 12 МБ в простое и ≤ 24 МБ во время разговора без локального TTS (HW-B1); локальный TTS irina — бюджет по замеру HW-B0 до начала B1"
  privacy: "ключи провайдеров никогда не возвращаются API и не попадают в логи; аудио микрофона уходит только провайдеру STT/realtime активного профиля"
acceptance_criteria_ids: [AC-201, AC-202, AC-203, AC-204, AC-205, AC-206, AC-207, AC-208, AC-209, AC-210, AC-211, AC-212, AC-213, AC-214, AC-215, AC-216, AC-217, AC-218, AC-219, AC-220, AC-221, AC-222, AC-223, AC-224, AC-225, AC-226, AC-227, AC-228, AC-229, AC-230, AC-231, AC-232, AC-233, AC-234, AC-235]
related:
  - docs/specs/2026-11-30-platform-foundation-secure-api.md
  - docs/specs/2026-11-30-tv-launcher-rewrite.md
  - docs/audio/phrases.md
  - docs/plans/roadmap.md
---

# Spec: «Мозг» — слой провайдеров голосового ассистента

Date: 2026-12-01
Status: draft, revision 3 — решения владельца внесены, ждёт ревью владельца
Slug: brain-provider-layer
Branch: feature/openstation-platform
Complexity: 9 / 10 (critical band: ключи, деньги и инструменты LLM с доступом к станции — `security-expert` обязателен)

---

## Context and Motivation

Этап 5 общего плана (`docs/plans/roadmap.md`): «любой сервис с OpenAI-совместимым протоколом (потоковый вывод, вызов инструментов, проверка возможностей), OpenAI Realtime, Anthropic, Gemini Live, раздельная схема STT + LLM + TTS. Управление из ТВ и приложения».

Заданные владельцем рамки:
- «мозг» принимает **любой** OpenAI-совместимый сервис (адрес + ключ + модель), а не фиксированный список;
- без зависимости от облака Яндекса;
- голос станции — встроенный Piper `irina` (платформенный AC-51): служебные фразы и, если провайдер не умеет говорить, озвучка ответов на самой станции.

### Как сейчас (снимок `feature/openstation-platform`, 2026-12-01)

| Что | Где | Ограничение |
|---|---|---|
| Единственный «мозг» — Gemini Live по WebSocket (`BidiGenerateContent`), голос в голос | `assistant/assistant_manager.cpp` (2096 строк; протокол, сессия, промпт, барж-ин в одном `session_worker`) | протокол Gemini вшит в менеджер |
| Режимы `assistant.mode = gemini \| wyoming \| off` | `config.hpp: AssistantConfig` | `wyoming` — внешний пайплайн Home Assistant, не «мозг» станции |
| Конфиг: `geminiApiKey`, `geminiModel` (`gemini-3.8-live`), `voiceName` (`Aoede`), `geminiProxyHost` (`smart-auto` / `ai-pool.comss.one`), `systemPrompt`, `googleSearch`, `agentMode`, `vadSilenceMs`, `followUpSec`, `maxSessionSec`, `freeBargeIn`, `echoGuard`, `memoryNotes` | `config.hpp:104–137` | ключ один и только Gemini; `secrets.json` (AC-6) знает ровно три секрета |
| Обход геоблока: TCP к прокси, TLS с SNI Google (сертификат Google проверяется, ключ прокси не виден) | `assistant/proxy_selector.*`, `TlsWsClient::connect(connect_host_override)` | только для Gemini |
| Аудио: микрофон 16 кГц mono → `audio/pcm;rate=16000`; ответ PCM 24 кГц → `play_pcm(rate)`; пре-ролл 450 мс; серверный VAD Gemini, `START_OF_ACTIVITY_INTERRUPTS`; `BargeInGate`, эхо-защита | `assistant_manager.cpp:1100–1130, 1240–1265, 1550–1610` | конец фразы и прерывание определяет сервер; своего endpointer для раздельной схемы нет |
| Активация: стоковый спотер «Алиса/Яндекс», KWS sherpa-onnx по имени, кнопка, пульт, текст (`/api/assistant/text`) | `wake_word.*`, `TriggerSource` | от провайдера не зависит — переиспользуется |
| Офлайн ASR sherpa-onnx (vosk-small ru) — только быстрые команды | `offline_asr.*`, `quick_commands.hpp` | остаётся как есть (решение владельца) |
| ~33 инструмента в формате Gemini, исполнитель — цепочка `if (name == …)` в `main.cpp:2250+`; инструменты плагинов | `assistant/tool_declarations.cpp`, `main.cpp`, `plugins/plugin_manager.*` | нет классов риска и связи со scopes; `shell_exec`/`adb_exec` только в dev-сборке (AC-2) |
| HTTP-клиент на mbedTLS, chunked, SSRF-guard (`forbid_local_destinations`) | `net/http_client.*`, `net/ssrf_guard.*` | тело читается целиком (≤ 512 КБ) — SSE невозможен; SSRF-guard запрещает loopback, link-local и адреса станции, адреса LAN других узлов разрешает |
| WS-клиент на mbedTLS | `assistant/tls_ws_client.*` | нет заголовков рукопожатия (нужен `Authorization` для OpenAI Realtime) |
| Служебные фразы — WAV `irina`, сгенерированные Piper при сборке | `docs/audio/phrases.md`, AC-51 | синтеза на устройстве нет |
| События: `state`, `transcript_delta`, `message`, `tool_call`, `error` → EventBus топик `assistant` (M1) | `emit_event` | нет событий о провайдере, переключении, расходе |
| История: в памяти, ≤ 30 записей, только для статуса | `history_` | между разговорами передаются только `memoryNotes` |
| Маршруты: `POST /api/assistant/{trigger,stop,text,test,agent_mode,update_announcement}` | `api/legacy/assistant_routes.cpp`, `docs/api/legacy-routes.md` | v1-маршрутов ассистента нет |

### Внешняя правда (T1/T2, проверено 2026-12-01)

| Протокол | Факты, важные для демона | Источник |
|---|---|---|
| OpenAI Chat Completions | `POST /v1/chat/completions`, `stream:true` → SSE `chat.completion.chunk`, `choices[].delta.content`, финал `data: [DONE]`; `stream_options.include_usage` (usage в последнем чанке); инструменты `{type:"function",function:{name,description,parameters,strict}}`, ответ `role:"tool"` + `tool_call_id`; `max_tokens` устарел → `max_completion_tokens`; OpenAI рекомендует Responses для новых проектов. Формат потоковых `delta.tool_calls[]` на странице справочника не показан → фиксируется фикстурами (AC-207) | https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create |
| OpenAI Responses | `function_call` с `call_id`, `response.function_call_arguments.delta/.done`, результат — `function_call_output`; новые модели OpenAI вызывают инструменты только через Responses | https://developers.openai.com/api/docs/guides/function-calling |
| Сторонние «OpenAI-совместимые» | Chat Completions — общий знаменатель; `/v1/responses` есть у Ollama ≥ 0.13.3 и vLLM (частично), у llama.cpp server нет (T3/T4, 2025-12 … 2026-05; перепроверить по changelog при реализации) | github.com/ollama/ollama/issues/13595; блог vLLM 2026-03-11 |
| OpenRouter | base URL `https://openrouter.ai/api/v1`; `Authorization: Bearer`; необязательные заголовки атрибуции `HTTP-Referer`, `X-OpenRouter-Title` (принимается и `X-Title`); есть `/chat/completions` и `/responses`; в SSE бывают строки-комментарии `: OPENROUTER PROCESSING` (игнорировать); ошибка посреди потока — HTTP 200, чанк с верхнеуровневым `error {code,message}` и `finish_reason:"error"`; ошибки до начала потока — HTTP 400/401/402/429/502/503; обрыв соединения отменяет запрос (у поддерживающих провайдеров — и биллинг); `usage.cost` в кредитах; `GET /api/v1/models` с `supported_parameters` (`tools`, `tool_choice`, `max_tokens`…) и фильтром `?supported_parameters=`; `GET /api/v1/key` — `usage_daily`, `limit_remaining`; 402 при нехватке кредитов (`error.metadata.limit_source`); `POST /audio/transcriptions` (JSON с base64 `input_audio{data,format}` или multipart `file`), `POST /audio/speech` (`response_format` `mp3\|pcm\|wav`, по умолчанию `pcm`, частота pcm не указана) | https://openrouter.ai/docs/api/reference/overview, …/reference/streaming, …/reference/limits, …/api-reference/models/get-models, …/api-reference/stt/create-transcription.md, …/api-reference/tts/create-speech.md |
| OpenAI Realtime | `wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1`, `Authorization: Bearer`; `audio/pcm` 24 кГц (вход тоже 24 кГц); `input_audio_buffer.append` (base64); VAD по умолчанию (`semantic_vad`); `response.output_audio.delta`; инструменты: `response.function_call_arguments.*` → `conversation.item.create{function_call_output}` → `response.create`; прерывание: `conversation.item.truncate{audio_end_ms}`, `response.cancel`; сессия ≤ 60 мин | https://developers.openai.com/api/docs/guides/realtime-websocket, …/guides/realtime-conversations |
| OpenAI STT | `POST /v1/audio/transcriptions` multipart (`file` WAV, `model`, `language`/`languages`, `prompt`, `keywords`, `stream`), ≤ 25 МБ; рекомендуемая модель `gpt-transcribe`; `whisper-1`, `gpt-4o(-mini)-transcribe` отключаются 2027-02-26 | https://developers.openai.com/api/docs/guides/speech-to-text |
| OpenAI TTS | `POST /v1/audio/speech` `{model,input,voice,response_format,instructions}`; `pcm` = сырой 24 кГц 16 бит; потоковая отдача chunked; `tts-1`, `tts-1-hd`, `gpt-4o-mini-tts` отключаются 2027-01-06 | https://developers.openai.com/api/docs/guides/text-to-speech |
| Anthropic Messages | `POST https://api.anthropic.com/v1/messages`, `x-api-key`, `anthropic-version: 2026-10-21`; SSE `message_start`, `content_block_start/delta/stop` (`text_delta`, `input_json_delta.partial_json`), `message_delta`, `message_stop`, `ping`, `error` (`overloaded_error`) | https://platform.claude.com/docs/en/build-with-claude/streaming |
| Anthropic Models | `GET /v1/models` возвращает `capabilities` (`structured_outputs`, `image_input`, `thinking`…), `max_input_tokens`, `lifecycle` | https://platform.claude.com/docs/en/api/models/list |
| Gemini Live | WSS; вход PCM 16 кГц LE, выход PCM 24 кГц LE; функции; аудио-сессия ≤ 15 мин без сжатия, соединение ≈ 10 мин; `contextWindowCompression.slidingWindow`; `sessionResumption` (хэндл 2 ч); `goAway.timeLeft` | https://aistudio.google.com/docs/live-api, …/live-api/session-management |
| OpenAI-совместимый `/v1/models` | в общем случае только `id`, `owned_by` — возможностей нет (OpenRouter и Anthropic — исключения с декларациями) | — |

Следствие для железа (S905X2, 2 ГБ RAM, C++ без SDK): нужны только JSON (`utils/json_min.hpp`), потоковый HTTP с SSE, WS с заголовками, base64 (есть), multipart (новый, тривиальный), WAV (есть `wav_pcm.hpp`), передискретизация 16→24 кГц. MP3/Opus-декодер не добавляется: облачный TTS обязан отдавать `wav` или `pcm` с известной частотой. Локальный TTS — через уже встроенный sherpa-onnx (новой библиотеки нет; новая модель — файл).

---

## Acceptance Criteria

### B0 — нейтральное ядро без изменения поведения

- [ ] **AC-201 — baseline текущего ассистента до любых правок.** Записаны: setup JSON Gemini (`openstationd --dump-setup-json` на 3 конфигах: по умолчанию, `googleSearch=true`, плагинные инструменты), вывод `--list-tools`, события `assistant` для сценария «текст → инструмент → ответ» на фейковом Gemini-сервере. Файлы — `daemon/tests/contract/brain/`. После B0 replay даёт 0 расхождений, кроме перечисленных в Change log.
- [ ] **AC-202 — реестр инструментов.** Инструменты описаны таблицей `ToolSpec {name, description, params (JSON Schema, типы в нижнем регистре), riskClass, blocking, confirm(args) }`; цепочка `if (name == …)` в `main.cpp` заменена реестром обработчиков. Кодировщики под диалекты: Gemini (`STRING`, `behavior`), OpenAI Chat, OpenAI Responses, Anthropic (`input_schema`), OpenAI Realtime. Тесты: golden-JSON на каждый диалект; Gemini-кодировщик даёт декларации baseline AC-201 байт-в-байт; неизвестный инструмент → `{"ok":false,"error":"unknown tool"}` (как AC-2).
- [ ] **AC-203 — классы риска инструментов.** У каждого инструмента (и у каждого действия инструмента с действиями разного риска) ровно один класс из `read`, `control`, `config`, `admin` — таблица §Tool risk table. Инструмент, чьи действия разного класса (`manage_apps`, `device_power`, `http_request`, `bluetooth_control`), делится на отдельные инструменты по классу. Инструменты плагинов — `admin`, пока манифест плагина не объявит класс ниже (объявление `read`/`control` принимается только для плагинов без shell-раннера). Тест `tool_risk_table_test` падает, если у инструмента нет класса.
- [ ] **AC-204 — интерфейсы провайдера.** `IRealtimeSession`, `ISttEngine`, `ILlmChat`, `ITtsEngine` (§Architecture); логика Gemini Live перенесена в `GeminiLiveSession` за `IRealtimeSession` без изменения поведения (replay AC-201). grep `BidiGenerateContent|realtimeInput|toolResponse` вне `daemon/src/brain/gemini_live*` — 0.
- [ ] **AC-205 — миграция конфига `brain_migration_v1`.** Одноразово (`security.migrations`):
  - `assistant.geminiApiKey` → ключ провайдера `gemini` (§Secrets); старое поле удаляется из `secrets.json` только после успешной записи нового (temp → fsync → rename, как AC-6);
  - создаются провайдер `gemini` (диалект `gemini_live`, `route = geminiProxyHost`) и профиль `gemini-live` (realtime, модель `geminiModel`, голос `voiceName`), он же активный;
  - `assistant.mode=wyoming|off` сохраняется (Wyoming вне «мозга»);
  - legacy-ключи `assistant.geminiApiKey|geminiModel|voiceName|geminiProxyHost` в `POST /api/config` пишут в провайдер/профиль `gemini` до удаления `legacy`-лаунчера (L5); чтение отдаёт `geminiApiKeySet`.
  - Тест на 5 сценариях: свежая установка (провайдеров нет, состояние «не настроен»), старый конфиг с ключом, без ключа, повторный старт, сбой записи на шаге 2 → откат без потери ключа.

### B1 — раздельная схема STT + LLM + TTS (OpenAI-совместимая) и голос станции

- [ ] **AC-206 — потоковый HTTP и SSE.** `HttpClientRequest.on_body_chunk(const char*, size_t) -> bool` (false = прервать) для ответов `200`, включая chunked; `SseParser` (`event`, `data`, многострочные `data`, комментарии `:` пропускаются, `\r\n`/`\n`, лимит строки 256 КБ). Без колбэка поведение клиента не меняется (существующие тесты). Тесты: SSE-фикстуры, разрезанные по каждому байту; фикстура с `: OPENROUTER PROCESSING`.
- [ ] **AC-207 — LLM: OpenAI Chat Completions.** Диалект `openai_chat`: потоковый текст; накопление `delta.tool_calls[]` по `index`; параллельные вызовы; `finish_reason` (включая `error`); верхнеуровневый `error` в чанке при HTTP 200 → ошибка хода `provider_error`; `usage` (с `stream_options.include_usage`) и `usage.cost`, если есть; `max_completion_tokens` с откатом на `max_tokens` при 400 на неизвестный параметр (результат запоминается в возможностях). Фикстуры: OpenAI, OpenRouter, Ollama, vLLM, llama.cpp (источник и дата в заголовке фикстуры).
- [ ] **AC-208 — облачный STT.** Диалект `openai_stt`: WAV 16 кГц mono; вариант запроса — свойство провайдера: `multipart` (`file`; OpenAI, OpenRouter) или `json_base64` (`input_audio{data,format:"wav"}`; OpenRouter). `language=ru` или `languages=["ru","en"]` по возможностям; `prompt` из словаря имён (как `kVocab`). Тест на фейковом сервере: оба варианта тела, оба варианта языка, 4xx/5xx/402.
- [ ] **AC-209 — облачный TTS.** Диалект `openai_tts`: по умолчанию запрашивается `response_format=wav` (частота берётся из заголовка; поток с размером данных `0`/`0xFFFFFFFF` поддерживается); `pcm` — только если в возможностях провайдера записана частота (`pcmRate`, OpenAI — 24000). Ответ LLM режется на предложения; TTS следующего предложения запрашивается, пока играет текущее (≤ 2 запросов в полёте). Провайдер, отдающий только mp3/opus, проверку `tts` не проходит. Тесты: резка предложений (сокращения, числа, многоточие), WAV-поток с неизвестной длиной, конвейер на фейковом сервере, отмена.
- [ ] **AC-210 — конец фразы и прерывание в раздельной схеме.** Конец фразы — локальный endpointer (порог по шуму, `assistant.vadSilenceMs`, максимум фразы 15 с); пре-ролл как сейчас. Барж-ин: слово активации или кнопка во время ответа останавливает воспроизведение, отменяет потоки LLM/TTS (обрыв соединения — у OpenRouter это и отмена биллинга) ≤ 150 мс. Тест: политика endpointer на синтетическом PCM; отмена — интеграционный на фейковом сервере.
- [ ] **AC-211 — цикл инструментов.** LLM → вызовы → результаты → LLM, не более `maxToolRounds` (по умолчанию 5) за ход; результат обрезается до 16 КБ; ошибка инструмента возвращается модели как результат. Тест на фейковом LLM: 0, 1, параллельные 3, превышение лимита раундов → короткий ответ пользователю.
- [ ] **AC-227 — голос станции для ответов (локальный TTS `irina`).** `StationTts` за `ITtsEngine`: sherpa-onnx offline TTS (уже в составе) + модель Piper `ru_RU-irina` в `/data/local/openstation/models/tts/irina/` (поставка как у моделей ASR). Используется, когда в pipeline-профиле `tts = station` — значение по умолчанию для нового pipeline-профиля; облачный TTS выбирается как альтернатива. Модель загружается при первом использовании и выгружается после `ttsIdleUnloadSec` (по умолчанию 120 с). Нет модели или не прошёл HW-гейт → `capability tts = fail`, профиль с `tts = station` не активируется (`422 capability_missing`), служебная фраза «Голос станции недоступен».
  - Предусловие: замер HW-B0 (§Prerequisites) до начала работ по AC-227; результат записывает бюджет RSS/CPU в `non_functional` этой спецификации. Если замер не укладывается в бюджет — AC-227 переносится, а значение по умолчанию для нового pipeline-профиля становится облачный TTS (запись в Change log).
  - Тесты: unit на фейковом движке (выбор, выгрузка по таймеру, отсутствие модели); integration на хосте с реальной моделью: «Привет» → PCM 22 050 Гц ненулевой длины; время синтеза фразы из 10 слов на хосте записывается как ориентир.

### B2 — остальные диалекты

- [ ] **AC-212 — Anthropic Messages.** SSE (`text_delta`, `input_json_delta`, `ping`, `error`/`overloaded_error`), `tool_use`/`tool_result`, промпт — поле `system`; заголовки `x-api-key`, `anthropic-version` (константа, обновляется вместе с фикстурами). Возможности — дополнительно из `capabilities` `/v1/models`. Фикстуры по документации 2026-10-21.
- [ ] **AC-213 — OpenAI Responses.** Диалект `openai_responses` без серверного состояния (`store:false`, история передаётся каждым запросом), `function_call`/`function_call_output`, `response.failed` → ошибка хода. Проверка возможностей пробует Responses и при отказе оставляет Chat.
- [ ] **AC-214 — OpenAI Realtime.** WS с заголовком `Authorization` (`TlsWsClient::connect(..., headers)`); вход — передискретизация 16→24 кГц, `input_audio_buffer.append`; выход `response.output_audio.delta` 24 кГц; инструменты; барж-ин `response.cancel` + `conversation.item.truncate{audio_end_ms = сыграно}`; `session.update` с промптом, голосом, VAD. Тесты: передискретизатор (АЧХ, длина), фейковый WS-сервер: «вопрос», «инструмент», «прерывание».
- [ ] **AC-215 — Gemini Live: долгие сессии.** При `maxSessionSec` > 600 — `sessionResumption` и `contextWindowCompression.slidingWindow`; по `goAway` — переподключение с хэндлом без потери хода. Тест на фейковом сервере с `goAway`.

### B3 — профили, проверка, запасной, расход, права, API

- [ ] **AC-216 — провайдеры и профили (модель данных).** `brain.json` (`0600`), ключи — в `secrets.json` (§Secrets).
  - Провайдер: `{id, name, dialects[], baseUrl, auth: bearer|x-api-key|query-key|none, extraHeaders (allowlist: HTTP-Referer, X-OpenRouter-Title, X-Title), sttBody: multipart|json_base64, route, lan: {allowedAddress?}, models[], capabilities, checkedAt}`.
  - Профиль: `{id, name, kind: realtime|pipeline, realtime:{provider, model, voice}, textLlm?:{provider, model}, stt:{provider, model}, llm:{provider, model, maxTokens, temperature}, tts:{station | {provider, model, voice}}, fallback: profileId?}`.
  - Лимиты: ≤ 16 провайдеров, ≤ 16 профилей, `id` `^[a-z0-9_-]{1,32}$`, `name` ≤ 40 символов (очистка как AC-51), `extraHeaders` значения ≤ 128 символов без CR/LF.
  - Тест сериализации и валидации, включая запрещённые заголовки (`Authorization`, `Host`, `Cookie` в `extraHeaders` → `422`).
- [ ] **AC-217 — проверка возможностей.** `POST …/check` (≤ 20 с на всё, ≤ 1 одновременной на провайдера): `models` (список; у OpenRouter — с `supported_parameters` и модальностями, у Anthropic — `capabilities`), `chat` (короткий ответ), `stream` (≥ 2 SSE-чанков), `tools` (принудительный вызов пробного `echo_probe` через `tool_choice`), `stt` (встроенный WAV 1 с «проверка»), `tts` (`wav`/`pcm` и частота), `realtime` (установка сессии), `account` (OpenRouter `GET /key`: `limit_remaining`, `usage_daily`). Результат `{capability: ok|fail|unknown, detail, latencyMs}`. Профиль нельзя сделать активным, если обязательная для его роли возможность `fail` (`422 capability_missing`); `unknown` — с предупреждением. Тесты на фейковых серверах: каждый вид отказа; модель без `tools` в `supported_parameters` → `tools = fail` без пробного вызова.
- [ ] **AC-218 — выбор и запасной профиль.** Активный профиль — `brain.active`, запасной — `fallback` активного профиля. Запасной обслуживает текущий ход, если основной не ответил: ошибка соединения/TLS, таймаут первого токена, HTTP 5xx, 429, 402 (нет кредитов), геоблок. Не включается на 401/403 (ошибка ключа озвучивается и показывается). После первого звука ответа провайдер внутри хода не меняется. При переключении станция голосом `irina` произносит фразу `brain_fallback` «Отвечает запасной ассистент» перед ответом запасного (решение владельца). Следующий ход снова начинается с основного; после 3 подряд неудач основного — 5 минут сразу запасной (без повторной фразы в эти 5 минут). Тест: матрица ошибок → решение (pure); интеграционный — переключение и фраза на фейковых серверах.
- [ ] **AC-219 — лимиты времени и объёма.** Соединение 8 с; первый токен LLM 6 с; ход целиком 60 с; STT 10 с; первый чанк TTS 4 с. Ход: ≤ 5 раундов инструментов, ответ ≤ `maxTokens` (по умолчанию 512 для голоса). История — в пределах разговора (до конца `followUpSec`), между разговорами — только `memoryNotes`. ≤ 30 ходов в минуту на станцию (защита от зацикливания). Тесты на каждый таймаут (фейковый сервер «молчит»).
- [ ] **AC-228 — счётчик расхода и дневной лимит.** Счётчик виден всегда (решение владельца): по провайдеру и по сумме за сегодня и за 30 дней — запросы, входные/выходные токены, секунды аудио (STT, TTS, realtime), стоимость, если провайдер её сообщает (`usage.cost` OpenRouter), иначе «—». Хранение `brain_usage.json` (`0600`), сутки — по местному времени станции; при неизвестном времени (нет SNTP) расход пишется в текущие сутки. Дневной лимит `brain.dailyLimit {enabled:false, requests?, cost?, action: warn}`: выключен по умолчанию; при 80 % — событие `usage_warning`, при 100 % — событие `usage_limit` и однократно за сутки фраза `brain_limit_reached` «Дневной лимит ассистента исчерпан». Поведение при достижении — предупреждение, ассистент продолжает работать (решение владельца); `action: block` в контракте зарезервирован и в этой спецификации не реализуется. Тесты: агрегация, смена суток, порог 80/100 %, однократность фразы, отсутствие `cost`.
- [ ] **AC-220 — инструменты, права и подтверждение.** Ход выполняется от имени субъекта:
  - голос на станции — политика `brain.tools` (по умолчанию: `read`, `control`, `config` — «разрешено», `admin` — «с подтверждением»);
  - текст через API — дополнительно пересечение со scopes токена вызывающего: инструмент класса выше scopes токена не объявляется (токен `control` не получает `config`/`admin`);
  - режим инструмента: `allow` | `confirm` | `off`; `off` и классы выше субъекта модели не объявляются вовсе;
  - `confirm`: перед исполнением создаётся запрос подтверждения (AC-234) и демон берёт модальный контекст `step_up` у `ModalArbiter` (платформенный Appendix A.2); станция произносит фразу `confirm_double_press` «Подтвердите двойным нажатием кнопки на станции или в приложении», LED/кольцо — индикация step-up (платформенный §10); подтверждение одним из каналов AC-234 за 30 с → исполнить; таймаут, отказ (долгое нажатие или «Отмена» в приложении) или `confirmation_busy` → модели возвращается `{"ok":false,"error":"not_confirmed"}` и фраза `confirm_cancelled` «Действие отменено»;
  - подтверждение — двойное нажатие на станции или подтверждение в приложении на сопряжённом устройстве (AC-234); голосовое «да» подтверждением не считается (решение владельца);
  - пометка критичности владельца (AC-235) главнее класса инструмента и типа устройства;
  - `ToolSpec.confirm(args)` может потребовать подтверждение и для инструмента класса ниже `admin` по аргументам (контракт умного дома, AC-229);
  - каждый вызов с подтверждением и каждый `admin`-вызов пишется в `audit_log`;
  - `fetch_url`/`http_request` — SSRF-guard как AC-2 всегда.
  - Тесты: матрица «субъект × класс × режим → объявлен / исполнен / подтверждение»; вызов необъявленного → `unknown tool`; подтверждение на фейковых `IInputEvents` и `IClock` (успех, таймаут 30 с, долгое нажатие, занятый контекст сопряжением); каналы — AC-234.
- [ ] **AC-229 — контракт риска для умного дома (без реализации хаба).** Будущие инструменты управления устройствами (этап умного дома) обязаны реализовать `confirm(args)` по таблице §Smart-home risk contract: подтверждение по умолчанию для типов, влияющих на безопасность дома; пометка критичности владельца для устройства (AC-235) переопределяет умолчание типа в обе стороны. Пока хаба нет, AC закрывается pure-функцией `smart_home_needs_confirmation(deviceType, action, ownerMark)` и её тестом на всю таблицу × три значения пометки (нет / критичное / не критичное); реестр устройств — в спецификации умного дома, UI пометок — §UI requirements п. 15.
- [ ] **AC-221 — сеть провайдеров.** Все запросы к провайдерам — с `forbid_local_destinations=true`, `max_redirects=0`.
  - Интернет — только `https://`.
  - `http://` разрешён только если `baseUrl` — адрес домашней сети: IPv4 RFC1918 (10/8, 172.16/12, 192.168/16), link-local (169.254/16, fe80::/10), IPv6 ULA (fc00::/7) — литералом или именем, которое при каждом подключении разрешается только в такие адреса. Иначе — `422 insecure_url` при сохранении и `destination_forbidden` при подключении (защита от DNS-rebinding в интернет по http).
  - Исключение из SSRF-guard для link-local: только адрес, указанный владельцем при создании/изменении провайдера (`lan.allowedAddress`, сохраняется как IP после разрешения); любой другой link-local, loopback и адреса самой станции запрещены всегда, в том числе для этого провайдера.
  - Провайдер с `http://` помечается `insecure:true`; клиенты показывают предупреждение «Соединение без шифрования: ключ и речь передаются по домашней сети открыто».
  - `route` (`smart-auto`/SNI-прокси) допустим только для `gemini_live`.
  - Тесты: `http://` на публичный адрес → отказ; `http://192.168.1.5` → ок + `insecure`; имя, разрешающееся в публичный адрес по http → `destination_forbidden`; link-local не из `allowedAddress` → `destination_forbidden`; loopback, адрес станции, redirect → отказ.
- [ ] **AC-222 — API `/api/v1/brain`.** Маршруты §API; OpenAPI обновлён; `scope_table_test` и `openapi-lint` зелёные. Ключ записывается только `PUT …/key` и никогда не возвращается (`apiKeySet`); смена `baseUrl`/`dialects`/`auth` стирает ключ, если новый не передан в том же запросе (AC-6). Тесты контракта на каждый маршрут, включая `403` и `step_up_required`.
- [ ] **AC-223 — события.** Топик `assistant` EventBus дополнен: `provider` (`{turnId, profileId, role, providerId, model}`), `fallback` (`{from, to, reason}`), `usage` (раз в ход: дельта счётчика), `usage_warning`/`usage_limit`, `confirm` (`{turnId, tool, state: waiting|confirmed|cancelled}`), `text_delta`/`text_done` для текстовых ходов (AC-230), `error.code` из закрытого списка (`not_configured`, `auth_failed`, `no_credits`, `quota`, `geo_blocked`, `timeout`, `capability_missing`, `network`, `provider_error`, `insecure_url`). Тексты для пользователя — на клиентах по коду. Тест на фейковой шине.
- [ ] **AC-224 — служебные фразы голосом станции.** В `docs/audio/phrases.md` (версия набора 2) добавлены: `brain_not_configured`, `brain_auth_failed`, `brain_unavailable`, `brain_offline`, `brain_fallback`, `brain_limit_reached`, `brain_no_credits`, `confirm_double_press`, `confirm_cancelled`, `station_voice_unavailable`, `home_which_device`, `home_which_room`. Текст `confirm_double_press`: «Подтвердите двойным нажатием кнопки на станции или в приложении». Встроенные WAV `irina` перегенерированы; пакеты голосов с `phrasesVersion` 1 становятся неполными (AC-51) — ожидаемо. Тест: каждый `error.code` → фраза или тон ошибки (pure-таблица); CI — наличие файлов.

### B3a — локальный быстрый путь и комната станции (контракт умного дома)

- [ ] **AC-233 — контракт реестра устройств.** Интерфейс `IDeviceRegistry` (реализует будущий хаб умного дома, этап 4 общего плана; здесь — только контракт и фейк):
  - `list() -> [Device {id, name, aliases[], type, room, capabilities: [on_off, open_close, brightness, position, temperature, mode]}]`;
  - `rooms() -> [Room {id, name, aliases[]}]`;
  - `execute(deviceId, Action {verb, value?}) -> {ok, error?}`;
  - Класс риска вычисляет «мозг»: `smart_home_needs_confirmation(type, action, ownerMark)` (AC-229, AC-235); пометки владельца хранит демон, а не хаб, — реестр их не знает.
  - Типы — закрытый список: `light`, `cover` (шторы), `socket`, `climate`, `fan`, `media`, `lock`, `gate`, `garage_door`, `alarm`, `leak_sensor`, `smoke_sensor`, `valve`, `boiler`, `heating`, `other`.
  - `FakeDeviceRegistry` (`daemon/tests/fakes/`) с набором комнат и устройств из `daemon/tests/vectors/home_fixture.json`. Пока хаба нет, в сборке — пустой реестр: быстрый путь умного дома и инструмент `home_control` не активны.
  - Тест: контрактный набор, который прогоняется против любой реализации `IDeviceRegistry` (фейк сейчас, хаб потом).
- [ ] **AC-231 — локальный быстрый путь для простых команд умного дома без LLM.** После слова активации фраза распознаётся офлайн (sherpa-onnx, тот же движок, что быстрые команды) и разбирается локальным парсером намерений `HomeIntentParser`:
  - действие: `on`, `off`, `open`, `close`, `brighter`, `dimmer`, `set` (значение: проценты, градусы, режим);
  - тип устройства по словарю (свет/лампа/люстра → `light`, шторы/жалюзи → `cover`, розетка → `socket`, кондиционер/климат/обогреватель → `climate`, …) или имя/алиас устройства из реестра;
  - комната — необязательно, по именам и алиасам комнат реестра;
  - словарь фраз и синонимов — `daemon/src/brain/home_intent_lexicon.hpp` (данные, не код), русские словоформы через нормализацию окончаний.
  - Уверенность `score ∈ [0,1]` — функция полноты разбора (действие и цель найдены однозначно, нет лишних значимых слов, есть подходящие устройства) и результата ASR; порог `brain.localIntentThreshold` (по умолчанию 0.85).
  - `score ≥ порога` → выполняется сразу, локально, без интернета и без расхода (в счётчик AC-228 не идёт), короткое подтверждение тоном/LED; иначе фраза (текст ASR не используется, в «мозг» уходит исходный звук по активному профилю) обрабатывается «мозгом» как обычно.
  - Подтверждение на быстром пути — по той же функции, что у «мозга»: `smart_home_needs_confirmation(type, action, ownerMark)` (AC-229); по умолчанию опасные типы (`lock`, `gate`, `garage_door`, `alarm`, `leak_sensor`, `smoke_sensor`, `valve`, `boiler`, `heating`) требуют подтверждения (AC-234: двойное нажатие или приложение), действия, повышающие безопасность (закрыть, поставить на охрану), — нет; пометка владельца (AC-235) главнее типа и здесь (решение владельца, заменяет прежнее «всегда подтверждение»).
  - Быстрый путь работает и без настроенного «мозга» и без интернета; при `score < порога` без интернета — фраза `brain_offline`.
  - Тесты: табличный корпус ≥ 150 фраз (`daemon/tests/vectors/home_intents.tsv`: фраза → ожидаемое намерение или «в мозг»), включая отрицательные («расскажи про свет в искусстве»), словоформы, числа словами; точность на корпусе ≥ 95 %, ложные срабатывания на отрицательных = 0; порог проверяется по обе стороны; опасный тип → подтверждение; работа без интернета на фейковом реестре.
- [ ] **AC-232 — комната станции.** Ключ `station.room` (id комнаты из реестра или пусто; scope `config`). Задаётся в мастере настройки (шаг «Где стоит станция», лаунчер AC-126) и в настройках.
  - Команда без комнаты применяется к комнате станции; с названной комнатой — к ней; «здесь/тут» = комната станции.
  - Несколько подходящих устройств в комнате → команда всем подходящим; ни одного → станция переспрашивает голосом `irina` фразой `home_which_device` «Не нашла такое устройство. Уточните, где оно» и слушает ответ (`followUpSec`); `station.room` пуст и комната не названа → фраза `home_which_room` «В какой комнате?».
  - Комната станции передаётся «мозгу» в контексте промпта («Станция стоит в комнате: <имя>»), инструмент `home_control` принимает `room` необязательным, пустой — комната станции.
  - Удаление комнаты в реестре → `station.room` становится пустым, событие `status` с предупреждением.
  - Тесты: разрешение цели (pure) на фейковом реестре: без комнаты, с комнатой, «здесь», несколько устройств, нет устройств, пустой `station.room`; контекст промпта содержит комнату; `config_defaults_test`: `station.room == ""`.

### B3b — каналы подтверждения и пометки критичности

- [ ] **AC-234 — подтверждение опасной команды: станция или приложение.** Запрос `ConfirmRequest {id (128 бит, случайный), turnId, origin, action: {tool, args}, summary, requiredScope, expiresAt = создание + 30 с, state: pending|approved|denied|expired}`.
  - `summary` («Открыть замок „Входная дверь“?») строит демон из `ToolSpec` и реестра, **не** из текста модели — модель не может подменить описание действия.
  - Каналы, кто первый: (а) двойное нажатие на станции (`step_up` через `ModalArbiter`, платформенный M2b); (б) приложение на сопряжённом устройстве: событие `confirm` в топике `assistant` (`{id, summary, expiresInSec}`) получают только клиенты с `requiredScope`; ответ `POST /api/v1/confirm/{id} {decision: approve|deny}` — токен со scope ≥ `requiredScope` (`admin` для `admin`-инструментов, `control` для действий устройств класса `control`); решение одноразовое (повтор → `409 confirm_resolved`), привязано к `id` и `turnId`, после `expiresAt` → `410 confirm_expired`; ≤ 3 одновременных запросов на станцию.
  - Подтверждение в приложении доступно только для команд, **начатых на станции**: голос, кнопки станции, пульт, ТВ-лаунчер (`origin ∈ {voice, station_button, remote, launcher}`). Для команд, начатых через API (`origin = api`: текстовый чат AC-230, любые v1-маршруты), подтверждение — только двойное нажатие на станции: это обычный step-up платформы, и он не ослабляется (каналы инициатора и подтверждающего не совпадают).
  - Чем отличается по угрозам: украденный токен приложения сам не может начать голосовую команду на станции — ему нужен уже ожидающий запрос, начатый человеком рядом со станцией, и он видит только `summary` этого запроса; инициировать опасное действие через API с тем же токеном и подтвердить его этим же токеном нельзя (нужно физическое нажатие). Остаточный риск — одобрение чужого ожидающего запроса в окне 30 с (Residual risks).
  - Доступность: канал (а) — с M2b (step-up и `ModalArbiter`); канал (б) — с M2a (TLS, сопряжение) и при наличии приложения; до этого — только (а).
  - Аудит: создание, решение, канал, `clientId` подтвердившего, истечение (`audit_log`).
  - Тесты (unit и integration на фейковой шине, `IInputEvents`, `IClock`): одобрение приложением; отказ приложением; двойное нажатие первым — ответ приложения `409`; истечение 30 с → `410` и «Действие отменено»; токен ниже `requiredScope` → `403` и событие ему не приходит; `origin = api` → `POST /confirm` отвечает `403 confirm_channel_not_allowed`, нажатие работает; повторное использование `id` → `409`; подбор `id` (случайный) → `404`; `summary` не зависит от текста модели.
- [ ] **AC-235 — пометки критичности владельца.** Владелец ставит или снимает пометку «критичное» на любом устройстве (по `deviceId`) и на любой команде (инструмент или действие инструмента): `brain.critical {devices: {<deviceId>: true|false}, tools: {<tool>[.<action>]: true|false}}` в `brain.json`.
  - Пометка главнее класса инструмента и типа устройства, в том числе на быстром пути AC-231 и для `admin`-инструментов (снять пометку с `device_power` = исполнять без подтверждения). Нет пометки → умолчание (класс `admin` и опасные типы AC-229 — критичны).
  - Режим `off` (AC-220) от пометки не зависит: выключенная команда модели не объявляется.
  - Изменение пометки — `PATCH /api/v1/brain/critical`, scope `admin`, плюс подтверждение AC-234 (двойное нажатие или приложение; если изменение начато из приложения — только двойное нажатие, как step-up платформы); с ТВ — диалог `local_admin` (AC-48) и подтверждение AC-234.
  - Каждое изменение пишется в `audit_log` (`critical_mark_changed`: цель, было, стало, `clientId`, канал подтверждения); `GET /api/v1/brain/critical` (`read`) отдаёт пометки и действующее значение по умолчанию.
  - Пометка ссылается на неизвестное устройство (удалено в хабе) → хранится, в списке помечается «устройство не найдено», удаляется владельцем.
  - Тесты: матрица «тип/класс × пометка (нет/true/false) → подтверждение» для «мозга» и быстрого пути; изменение без подтверждения → `step_up_required`; запись аудита; `read` не меняет.

### B4 — клиенты

- [ ] **AC-225 — ТВ: раздел «Ассистент» (дополнение AC-125 лаунчера, L4a+).** Реализует §UI requirements для ТВ целиком; минимальный состав AC-125 заменяется этим. Unit-тесты ViewModel на фейковом `DaemonClient`: каждый маршрут §API, откат при ошибке, ключ не показывается после сохранения, предупреждение `insecure`, диалог подтверждения `local_admin` (AC-48) перед созданием провайдера и вводом ключа, отображение счётчика и лимита, состояния «не настроен / проверка / ошибка с „Повторить“ / нет сети».
- [ ] **AC-226 — приложение (после M2a).** Тот же состав по §UI requirements через `/api/v1/brain` по TLS; создание провайдера, смена адреса и ввод ключа требуют step-up на станции. Остальное — спецификация приложения; эта спецификация задаёт контракт API и состав экранов.
- [ ] **AC-230 — текстовый чат из приложения.** `POST /api/v1/assistant/text {text, speak:false}` → `202 {turnId}`; ответ потоком событий `text_delta`/`text_done` с `turnId` в топике `assistant`; `speak:true` — дополнительно озвучка на станции (решение владельца: по умолчанию ответ только текстом в приложении, переключатель «Озвучить на станции»). Текстовый ход идёт через LLM профиля: pipeline — `llm`, realtime — `textLlm`; у realtime-профиля без `textLlm` и `speak:false` → `422 text_unsupported`. Права — AC-220 (пересечение scopes), подтверждение — на станции. Legacy `/api/assistant/text` не меняется. Тесты: оба значения `speak`, `422`, пересечение scopes, события по `turnId`.

---

## Architecture

```
            триггеры (спотер, KWS, кнопка, пульт, текст API)
                              │
                     AssistantManager (состояния, аудио, барж-ин, события)
                              │
                       BrainRouter ── профиль, запасной, лимиты, расход
                    ┌─────────┴──────────────┐
          realtime-профиль              pipeline-профиль
          IRealtimeSession              ISttEngine → ILlmChat ⇄ ToolRegistry(+confirm) → ITtsEngine
          ├ GeminiLiveSession           ├ OpenAiStt (multipart | json_base64)
          └ OpenAiRealtimeSession       ├ OpenAiChat / OpenAiResponses / AnthropicMessages
                                        └ StationTts (irina, sherpa-onnx) / OpenAiTts
                              │
   транспорт: HttpClient(+SSE, SSRF, LAN-политика) · TlsWsClient(+headers) · secrets_store · usage_store
```

- **Провайдер** — «куда и как подключаться». **Профиль** — «что делает ассистент» (провайдер и модель на роль). Один провайдер обслуживает несколько ролей (OpenRouter: STT + LLM + TTS).
- **Диалекты** — закрытый список: `openai_chat`, `openai_responses`, `anthropic`, `gemini_live`, `openai_realtime`, `openai_stt`, `openai_tts`. «Любой OpenAI-совместимый сервис» = любой `baseUrl` с диалектами `openai_*`. Список сервисов открыт, список протоколов закрыт.
- **PromptBuilder** — один системный промпт для всех диалектов (персона, правила, контекст, плагины, память); упоминания инструментов в тексте генерируются из реестра с учётом политики.
- **Аудио** не меняется: `feed_audio_16k`, `play_pcm(rate)`. Для pipeline добавляется endpointer (AC-210).
- **Память:** буфер фразы ≤ 15 с × 16 кГц × 2 Б = 480 КБ; очередь TTS ≤ 2 предложения; модель `irina` — только пока нужна (AC-227).
- **Офлайн-ASR** остаётся только для быстрых команд (решение владельца); облачный STT обязателен для pipeline.

## Secrets

- `secrets.json` расширяется полем `providers: {"<providerId>": {"apiKey": "…", "boundTo": "<норм. scheme://host:port>"}}`; три поля AC-6 не меняются (кроме переноса Gemini, AC-205). Чтение `secrets_read` считает неизвестные ключи верхнего уровня допустимыми (совместимость отката).
- Ключ отправляется, только если текущий `baseUrl` нормализуется в `boundTo`; иначе соединение блокируется до повторного ввода ключа.
- Logger редактирует `Authorization`, `x-api-key`, параметр `key=` до записи; канареечный корпус AC-6 дополнен ключами провайдеров.

## Tool risk table

| Класс | Инструменты (по умолчанию: `read`/`control`/`config` — разрешено, `admin` — с подтверждением) |
|---|---|
| `read` | `web_search`, `get_weather`, `fetch_url`, `http_get`, `get_device_status`, `system_info` |
| `control` | `set_volume`, `play_sound`, `set_mic_mute`, `set_led_ring`, `set_led_screen`, `draw_led_icon`, `show_screen_banner`, `manage_timer`, `tv_hdmi_cec`, `remote_control`, `find_remote`, `type_text`, `music_control`, `launch_app`, `stop_assistant`, `set_audio_route`, `bluetooth_toggle`, будущие `home_control` (с `confirm(args)`, AC-229) |
| `config` | `set_eq_preset`, `set_assistant_voice`, `set_assistant_name`, `set_styles`, `set_location`, `manage_memory`, `set_mic_sensitivity` |
| `admin` | `http_send` (не-GET), `mqtt_publish`, `device_power` (reboot/shutdown), `install_app`, `uninstall_app`, `bluetooth_pair`, `setup_remote`, инструменты плагинов без объявленного класса |

Разделение `manage_apps` → `launch_app`/`install_app`/`uninstall_app`, `http_request` → `http_get`/`http_send`, `bluetooth_control` → `bluetooth_toggle`/`bluetooth_pair` меняет имена инструментов для модели (не API демона) — записывается в Change log после B0 как ожидаемое расхождение с baseline.

## Smart-home risk contract

Подтверждение двойным нажатием по умолчанию требуют действия, влияющие на безопасность дома (решение владельца):

| Тип устройства | Действия с подтверждением |
|---|---|
| `lock` (замок двери) | открыть |
| `gate`, `garage_door` | открыть |
| `alarm` (охранная сигнализация) | снять с охраны |
| `leak_sensor`, `smoke_sensor` | отключить, снять с контроля |
| `valve` (вода, газ) | открыть, закрыть |
| `boiler`, `heating` (котёл, отопление) | любое изменение режима и выключение |

Свет, шторы, розетки, климат, сценарии — без подтверждения. Пометка критичности владельца (AC-235) переопределяет таблицу в обе стороны, в том числе на быстром пути. Сценарий, содержащий действие с подтверждением, требует подтверждения целиком. Закрыть замок/ворота, поставить на охрану — без подтверждения (действие повышает безопасность).

## API (`/api/v1/brain`; TLS и loopback с токеном)

| Method | Path | Scope | Step-up | Описание |
|---|---|---|---|---|
| GET | `/api/v1/brain` | `read` | — | активный и запасной профиль, профили, провайдеры (без ключей, `apiKeySet`, `insecure`), возможности, состояние |
| POST | `/api/v1/brain/active` | `config` | нет | `{profileId}`; `422 capability_missing` |
| POST / PATCH / DELETE | `/api/v1/brain/profiles[/{id}]` | `config` | нет | профили ссылаются только на существующих провайдеров |
| POST / PATCH / DELETE | `/api/v1/brain/providers[/{id}]` | `admin` | да (`local_admin` лаунчера — диалог AC-48) | создание; смена адреса, диалектов, авторизации, заголовков |
| PUT | `/api/v1/brain/providers/{id}/key` | `admin` | да (то же) | `{apiKey}` → `204`; значение не возвращается никогда |
| POST | `/api/v1/brain/providers/{id}/check` | `config` | нет | AC-217; `429` при параллельной проверке |
| GET | `/api/v1/brain/providers/{id}/models` | `read` | — | кэш последней проверки; `?tools=true` — только модели с инструментами |
| GET / PATCH | `/api/v1/brain/tools` | GET `read`, PATCH `admin` | PATCH — да | классы, режимы `allow\|confirm\|off` |
| GET / PATCH | `/api/v1/brain/critical` | GET `read`, PATCH `admin` | PATCH — подтверждение AC-234 | пометки критичности AC-235 |
| POST | `/api/v1/confirm/{id}` | ≥ `requiredScope` запроса | — (сам является подтверждением) | AC-234; `403 confirm_channel_not_allowed` для `origin = api` |
| GET | `/api/v1/brain/usage` | `read` | — | счётчик AC-228 (сегодня, 30 дней, по провайдерам) |
| PATCH | `/api/v1/brain/limits` | `config` | нет | дневной лимит AC-228 |
| POST | `/api/v1/brain/test` | `control` | — | `{profileId?, text}`: пробный ход без инструментов `admin`, ответ текстом и опционально голосом |
| POST | `/api/v1/assistant/trigger`, `/stop` | `control` | — | v1-аналоги legacy |
| POST | `/api/v1/assistant/text` | `control` | — | AC-230 |

Создание провайдера и ключ — `admin` + step-up: адрес и ключ определяют, куда уходят речь, ключ и результаты инструментов (тот же принцип, что `assistant.geminiApiKey` в платформенном §5).

---

## UI requirements (ТВ и приложение)

Общие для обоих клиентов; по ним рисуются макеты (дизайн Paper × Signal). Подписи — из ресурсов, состояние не передаётся только цветом, ключ после сохранения не показывается никогда (только «Ключ задан»).

1. **«Ассистент» — главный экран раздела.**
   - Карточка состояния: активный профиль, его схема («Голос в голос» / «Раздельная: распознавание → модель → голос»), здоровье (готов / проверка / ошибка с кодом и «Повторить» / не настроен / нет сети).
   - Строка «Запасной: <профиль> | не задан».
   - Строка расхода за сегодня: запросы, стоимость или «—», индикатор лимита (если включён).
   - Переходы: Профили, Сервисы, Инструменты и разрешения, Расход и лимит, Проверка, Персона (имя, слово активации, характер — из текущего AC-125).
   - Пустое состояние (нет провайдеров): «Ассистент не настроен» + «Добавить сервис».
2. **Сервисы (провайдеры).** Список: имя, адрес (домен), значок «без шифрования» для `insecure`, «Ключ задан/не задан», результат последней проверки по ролям. Действия: добавить, открыть, удалить (подтверждение).
3. **Добавить сервис — мастер.**
   1. Шаблон: OpenRouter, OpenAI, Anthropic, Gemini, «Локальный сервер в сети», «Другой OpenAI-совместимый». Шаблон только заполняет поля.
   2. Адрес (`baseUrl`) — с подсказкой; для `http://` — предупреждение и проверка «только домашняя сеть».
   3. Протокол(ы) — по шаблону, редактируемо (для «Другого» — Chat Completions по умолчанию).
   4. Ключ — ввод (ТВ: системная клавиатура; приложение: поле с вставкой), необязателен для локального сервера.
   5. Подтверждение: ТВ — диалог `local_admin` (AC-48); приложение — «Нажмите дважды кнопку на станции» с ожиданием и отменой.
   6. Проверка — прогресс по возможностям (модели, ответ, поток, инструменты, распознавание, голос), итог ok / fail / неизвестно с пояснением.
4. **Экран сервиса.** Поля шага 3 (смена адреса — с предупреждением «ключ будет стёрт»), «Изменить ключ», «Проверить», список моделей, для OpenRouter — остаток кредитов и расход сегодня из `account`.
5. **Выбор модели.** Список с поиском; фильтры «умеет инструменты», «распознавание», «голос»; ручной ввод id; у модели — значки возможностей; модель без инструментов помечается «без управления станцией».
6. **Профили.** Список, активный отмечен; создать из шаблона «Голос в голос» или «Раздельная схема»; сделать активным; задать запасной.
7. **Редактор профиля.**
   - «Голос в голос»: сервис, модель, голос, модель для текстового чата (необязательно).
   - «Раздельная схема»: три блока — Распознавание (сервис, модель), Модель (сервис, модель, длина ответа), Голос («Голос станции (irina)» по умолчанию или облачный: сервис, модель, голос, «Прослушать»).
   - Запасной профиль; предупреждения о возможностях `fail`/`unknown` у выбранного.
8. **Инструменты и разрешения.** Группы по классам (Сведения, Управление, Настройки, Опасные); у каждого инструмента — «Разрешено / С подтверждением / Выключено»; пояснение «Подтверждение — двойное нажатие кнопки на станции или в приложении». Изменение — step-up (ТВ — диалог `local_admin`). Место под будущий раздел «Устройства умного дома: требует подтверждения» (AC-229).
9. **Расход и лимит.** Сегодня и 30 дней: запросы, токены, минуты аудио, стоимость (или «—»), по сервисам. Переключатель «Дневной лимит» (выключен), значение (запросы и/или стоимость), пояснение «При достижении — предупреждение, ассистент продолжит работать».
10. **Проверка.** Поле текста (по умолчанию «Какая сейчас погода?»), «Спросить текстом», «Спросить и озвучить»; результат: ответ, время до первого слова, использованный профиль, переключение на запасной.
11. **Приложение — чат.** Лента сообщений, поле ввода, переключатель «Озвучить на станции» (выключен), индикатор ожидания подтверждения на станции (для команд из чата — только кнопкой станции), ошибки по кодам.
12. **Комната станции.** В настройках (ТВ: раздел «Ассистент» → «Комната станции»; приложение — аналогично) и шаг мастера настройки «Где стоит станция» (лаунчер AC-126, после выбора сети): список комнат из реестра, «Не указана»; пока хаба нет — пункт скрыт, шаг мастера пропускается. Пояснение: «Команды без названия комнаты относятся к этой комнате».
13. **Быстрые команды умного дома.** В «Инструменты и разрешения»: переключатель «Быстрые команды без интернета» (включён), ползунок «Строгость распознавания» (порог `localIntentThreshold`, 0.70–0.95); пояснение, что опасные устройства всегда требуют двойного нажатия.
14. **Запрос подтверждения в приложении (AC-234).** Системное уведомление и модальная карточка поверх любого экрана: заголовок «Подтвердите действие», текст `summary` («Открыть замок „Входная дверь“?»), источник («Голосом на станции», «С ТВ»), таймер обратного отсчёта 30 с, кнопки «Подтвердить» и «Отмена» («Отмена» — по умолчанию в фокусе); по истечении — «Время вышло», карточка закрывается; если подтверждено кнопкой станции или другим устройством — «Уже подтверждено на станции»/«Решение уже принято». Несколько запросов — очередь, по одному. На ТВ во время ожидания — плашка «Ожидает подтверждения: кнопка станции или приложение».
15. **Пометки критичности (AC-235).** Раздел «Подтверждение действий» (ТВ: «Ассистент» → «Инструменты и разрешения»; приложение — то же): две вкладки — «Устройства» (по комнатам; у каждого устройства тип, значок «по умолчанию критичное» и переключатель «Требует подтверждения» с состоянием «по умолчанию / вкл / выкл» и «Сбросить к умолчанию») и «Команды» (инструменты и действия по классам, тот же переключатель). Снятие пометки с опасного по умолчанию — предупреждение «Действие будет выполняться без подтверждения». Сохранение запрашивает подтверждение (ТВ — диалог и кнопка станции или приложение; приложение — кнопка станции). Пока хаба нет — вкладка «Устройства» скрыта. Внизу — «Журнал изменений» (последние 20 записей аудита).
16. **Состояния и обратная связь.** Загрузка, пусто, ошибка с «Повторить», нет сети, `step_up_required` (инструкция), `capability_missing` (какая возможность), `insecure_url`, `no_credits`. Back доступен во всех состояниях.

---

## Milestones

| Веха | Содержание | AC | Зависит от |
|---|---|---|---|
| B0 | baseline, реестр и классы инструментов, интерфейсы, Gemini за интерфейсом, миграция; замер HW-B0 на Xiaomi Mi Box 4 (замена станции) | AC-201…AC-205 | M1 (EventBus); HW-B0 — Mi Box 4 |
| B1 | SSE, OpenAI Chat, STT, TTS, endpointer/барж-ин, цикл инструментов, голос станции | AC-206…AC-211, AC-227 | B0; AC-227 — HW-B0 |
| B2 | Anthropic, Responses, OpenAI Realtime, долгие сессии Gemini | AC-212…AC-215 | B1 |
| B3 | модель данных, проверка, запасной, лимиты, расход, права и подтверждение, умный дом (контракт), сеть, API, события, фразы | AC-216…AC-224, AC-228, AC-229 | B1; удалённый доступ — M2a; step-up и `ModalArbiter` — M2b |
| B3a | контракт реестра устройств, локальный быстрый путь, комната станции | AC-231…AC-233 | B3 (AC-220, AC-229); активация в продукте — хаб (этап 4) |
| B3b | подтверждение в приложении, пометки критичности | AC-234, AC-235 | B3; канал станции — M2b; канал приложения — M2a + приложение |
| B4 | ТВ (лаунчер L4a+), приложение, текстовый чат | AC-225, AC-226, AC-230 | B3, лаунчер L4a, приложение |

Готовность: `closed-emulator` — автотесты на имитаторах провайдеров (фейковые HTTP/SSE/WS-серверы) + ручной прогон владельцем на реальном ключе OpenRouter (§Manual acceptance). `closed-hw` — на станции на этапе 7: HW-B0s (повтор замера синтеза `irina` на станции, сравнение с Mi Box 4), HW-B1 (RSS), HW-B2 (задержка), HW-B3 (барж-ин и эхо на динамиках станции).

**HW-чек-лист «Мозга».**

| Проверка | Устройство | Когда | Критерий |
|---|---|---|---|
| HW-B0 | Xiaomi Mi Box 4 (Android 9, Amlogic) — замена станции | до начала AC-227 (B1) | RSS синтеза, пик CPU, RTF фразы 10 слов при работающем фоновом процессе, имитирующем KWS; бюджет записан в `non_functional` с пометкой «замер на Mi Box 4» |
| HW-B0s | Станция | этап 7 | те же метрики на станции; расхождение с Mi Box 4 > 30 % → пересмотр бюджета и значения TTS по умолчанию |
| HW-B1 | Станция | этап 7 | рост RSS демона в бюджете `non_functional` |
| HW-B2 | Станция | этап 7 | задержка p50/p95 по `non_functional` |
| HW-B3 | Станция | этап 7 | барж-ин ≤ 150 мс, без самоактивации от эха |

## Prerequisites

| Prerequisite | Status | Owner | Exit criterion | Блокирует |
|---|---|---|---|---|
| HW-B0: замер памяти и CPU локального TTS `irina` (sherpa-onnx + Piper `ru_RU-irina-medium`) | ⬜ Todo | Human (устройство) + Agent (скрипт замера) | замер на Xiaomi Mi Box 4 (Android 9, Amlogic) как замене станции (решение владельца 2026-12-01): RSS процесса синтеза, пик CPU, RTF фразы 10 слов; результат в `docs/research/`, бюджет в `non_functional`; повтор на станции — HW-B0s на этапе 7 | AC-227 |
| Фикстуры провайдеров (OpenAI, OpenRouter, Anthropic, Ollama, vLLM, llama.cpp) | ⬜ Todo | Agent | записаны или собраны по официальной документации, с датой и ссылкой | AC-207, AC-212, AC-213 |
| Перегенерация фраз `irina` (версия набора 2) | ⬜ Todo | Agent | WAV в `daemon/assets/voices/irina/`, CI зелёный | AC-224 |
| Ключ OpenRouter владельца | ⬜ Todo | Human | владелец вводит ключ сам на станции; в репозиторий и логи не попадает | §Manual acceptance |

## Manual acceptance (владелец, OpenRouter)

Провайдер из шаблона OpenRouter (`https://openrouter.ai/api/v1`, `X-OpenRouter-Title: OpenStation`), ключ вводит владелец:
1. «Проверить»: `models`, `chat`, `stream`, `tools`, `account` — ok; `stt`/`tts` — по выбранным моделям.
2. Профиль «Раздельная схема»: STT — модель транскрипции OpenRouter, LLM — модель с `tools`, голос — станция (irina). Вопрос голосом «какая погода» → ответ голосом, вызван `get_weather`.
3. Команда «сделай громче» → `set_volume` без подтверждения; «перезагрузи станцию» → просьба о двойном нажатии, отказ по таймауту → «Действие отменено».
4. Запасной: основной профиль с неверным адресом → фраза «Отвечает запасной ассистент» и ответ.
5. Счётчик: стоимость за сегодня совпадает с `usage_daily` из `GET /key` с точностью до последнего хода.
6. Текст из приложения (после M2a) или `POST /api/v1/assistant/text` с `speak:false` → только текст; с `speak:true` → и голос.

## Affected Modules and Files

| Module / File | Change type | Notes |
|---|---|---|
| `daemon/src/assistant/assistant_manager.{hpp,cpp}` | Modify | протокол Gemini вынесен; состояние, аудио, барж-ин остаются |
| `daemon/src/brain/` (`router`, `profiles`, `prompt_builder`, `tool_registry`, `tool_codecs`, `gemini_live`, `openai_realtime`, `openai_chat`, `openai_responses`, `anthropic`, `openai_stt`, `openai_tts`, `station_tts`, `capability_probe`, `fallback_policy`, `usage_store`, `lan_policy`, `endpointer`, `resampler`, `sentence_splitter`, `sse_parser`, `multipart`, `smart_home_risk`, `device_registry` (интерфейс), `home_intent_parser`, `home_intent_lexicon`, `home_target_resolver`) | New | pure-логика отделена от транспорта |
| `daemon/src/assistant/tool_declarations.cpp`, `main.cpp` (исполнитель) | Modify | → реестр |
| `daemon/src/net/http_client.{hpp,cpp}`, `net/ssrf_guard.{hpp,cpp}` | Modify | `on_body_chunk`; исключение `allowedAddress` для link-local; LAN-проверка для `http://` |
| `daemon/src/assistant/tls_ws_client.{hpp,cpp}` | Modify | заголовки рукопожатия |
| `daemon/src/security/secrets_store.{hpp,cpp}`, `config.{hpp,cpp}` | Modify | ключи провайдеров, миграция |
| `daemon/src/core/modal_arbiter.*`, `daemon/src/brain/confirm_requests.*`, `daemon/src/brain/critical_marks.*` | Modify / New | подтверждение инструмента как `step_up`, запросы подтверждения для приложения, пометки критичности |
| `daemon/src/plugins/plugin_manager.*` | Modify | класс риска инструмента в манифесте |
| `daemon/src/api/v1/brain_routes.*`, `docs/api/openapi-v1.yaml` | New / Modify | §API |
| `docs/audio/phrases.md`, `daemon/assets/voices/irina/` | Modify | версия 2, новые фразы |
| `daemon/tests/brain/`, `daemon/tests/contract/brain/`, `daemon/tests/fakes/fake_provider_server.*`, `daemon/tests/fakes/fake_device_registry.*`, `daemon/tests/vectors/home_intents.tsv`, `home_fixture.json` | New | имитаторы HTTP/SSE/WS, фейковый реестр, корпус фраз |
| `daemon/src/assistant/assistant_manager.cpp`, `quick_commands.hpp` | Modify | быстрый путь умного дома рядом с быстрыми командами (AC-231) |
| `config.{hpp,cpp}` | Modify | `station.room`, `brain.localIntentThreshold` |
| `launcher-next/` (мастер, AC-126) | Modify | шаг «Где стоит станция» |
| `launcher-next/` (раздел «Ассистент») | Modify | AC-225 |

## Testing (complexity 9 → critical band)

- Unit: SSE-парсер, multipart, передискретизатор, резка предложений, endpointer, кодировщики инструментов (golden), политика запасного, матрица прав и подтверждения, LAN-политика, счётчик расхода, риск умного дома, миграция, валидация модели данных.
- Integration: имитаторы провайдеров на loopback (SSRF-guard исключает их через `exempt_for_test`, как в существующих тестах), сценарии на каждый диалект, включая особенности OpenRouter; replay baseline AC-201.
- Contract: OpenAPI + `scope_table_test` для `/api/v1/brain`.
- Manual: §Manual acceptance.
- Expert reviews: `security-expert` (ключи, права и подтверждение, SSRF и LAN-исключение), `performance-expert` (RSS, задержки, локальный TTS).

## Technical Constraints

- C++17 + mbedTLS + существующие `json_min`, `base64`, `wav_pcm`, sherpa-onnx; новых библиотек нет. Модель `irina` для локального TTS — файл данных, поставка как у моделей ASR; лицензия — риск, уже принятый владельцем (платформенный Residual risks).
- MP3/Opus не декодируются — облачный TTS только `wav`/`pcm`.
- Демон работает от root: всё, что LLM может сделать инструментом, ограничено AC-220, SSRF-guard и AC-221; shell у LLM нет (AC-2).

## Decisions Made

| Decision | Choice | Rationale | Отвергнутые альтернативы |
|---|---|---|---|
| Что значит «любой провайдер» | Открытый список сервисов, закрытый список протоколов | Протоколы конечны и тестируемы фикстурами | Плагины-провайдеры: исполняемый код в root-демоне |
| OpenAI-совместимый LLM | Chat Completions по умолчанию, Responses — опция с автоопределением | Chat — общий знаменатель (llama.cpp без Responses); новые модели OpenAI требуют Responses для инструментов | Только Responses |
| Возможности | Пробы + декларации (Anthropic `capabilities`, OpenRouter `supported_parameters`) | `/v1/models` большинства серверов возможностей не сообщает | Доверять имени модели |
| Опасные действия голосом | Подтверждение двойным нажатием на станции (`step_up` через `ModalArbiter`) или в приложении на сопряжённом устройстве (одноразовый запрос, 30 с, scope действия); для команд, начатых через API, — только кнопка станции | Решения владельца 2026-12-01; голосовое «да» подделывается звуком с ТВ; step-up платформы для API не ослабляется | Голосовое «да»; полный запрет; приложение как подтверждение для API-команд |
| Пометки критичности | Владелец ставит и снимает пометку на любом устройстве и команде, пометка главнее типа и класса (и на быстром пути); изменение — `admin` + подтверждение, аудит | Решение владельца 2026-12-01 | Опасные типы всегда с подтверждением |
| HW-B0 | Замер на Xiaomi Mi Box 4, повтор на станции на этапе 7 | Решение владельца 2026-12-01: станция не прошивается до этапа 7 | Ждать станцию |
| Умный дом | Подтверждение по умолчанию для замков, ворот/гаража, снятия с охраны, отключения датчиков протечки/дыма, кранов, котла/отопления; пометка устройства переопределяет | Решение владельца 2026-12-01 | Всё с подтверждением; ничего |
| Права инструментов | Классы = scopes платформы; режимы `allow/confirm/off`; невидимость инструментов выше набора | Повторно использует модель прав M1/M2 | Отказ при вызове |
| Запасной | Автоматически на ход + фраза `irina` «Отвечает запасной ассистент» | Решение владельца 2026-12-01 | Молча; без переключения |
| Расход | Счётчик всегда; дневной лимит выключен, при достижении — предупреждение | Решение владельца 2026-12-01 | Жёсткий лимит по умолчанию |
| Сеть без TLS | `http://` только для адресов домашней сети с предупреждением; link-local — только адрес, указанный владельцем | Решение владельца 2026-12-01; loopback и адреса станции закрыты всегда (иначе ключ уходит на `127.0.0.1:8080`) | Только https; любые http |
| Озвучка ответов | Голос станции `irina` локально по умолчанию для pipeline, облачный TTS — альтернатива; HW-замер до реализации | Решение владельца 2026-12-01 | Только облачный TTS |
| Офлайн-ASR | Только быстрые команды, как сейчас | Решение владельца 2026-12-01 | Вариант STT для pipeline |
| Текст из приложения | Ответ текстом; «Озвучить на станции» — переключатель | Решение владельца 2026-12-01 | Всегда голос |
| Приёмка | Имитаторы в автотестах + ручная проверка владельцем на OpenRouter | Решение владельца 2026-12-01 | Только имитаторы |
| Простые команды умного дома | Локальный быстрый путь (офлайн-ASR + парсер намерений с порогом), иначе — «мозг» | Дополнение владельца 2026-12-01: без интернета и без расхода | Всё через LLM |
| Комната по умолчанию | `station.room`; команда без комнаты — в комнату станции, несколько устройств — всем, ни одного — переспросить | Дополнение владельца 2026-12-01 | Всегда переспрашивать |
| Модель устройств и комнат | Только контракт `IDeviceRegistry` + фейк; реализация — хаб (этап 4) | Дополнение владельца 2026-12-01 | Модель в этой спецификации |
| Ключи | Расширение `secrets.json` с привязкой к адресу | Тот же механизм и тесты, что AC-6 | Отдельное хранилище |
| Геообход | `smart-auto` только для Gemini Live; остальным — свой `baseUrl` | SNI-прокси работает только с конкретными хостами | Общий SNI-прокси |
| Wyoming | Вне «мозга», режим сохраняется | Внешний пайплайн HA, не провайдер | Wyoming как провайдер STT/TTS — позже |

## Assumptions (решено автором без вопроса владельцу)

- ASSUMPTION: создание провайдера, ключ и политика инструментов — `admin` + step-up, выбор профиля и лимит — `config` — аналог `assistant.geminiApiKey` в платформенной спецификации — понизить правкой таблицы §API.
- ASSUMPTION: история между разговорами провайдеру не передаётся, только `memoryNotes` (как сейчас) — окно истории станет полем профиля.
- ASSUMPTION: дневной лимит считает запросы и/или стоимость, сутки — по местному времени станции — сменить на UTC (как у OpenRouter `usage_daily`) одной константой.
- ASSUMPTION: после 3 подряд неудач основного профиля 5 минут сразу используется запасной — числа в `fallback_policy`.
- ASSUMPTION: для OpenRouter демон шлёт `X-OpenRouter-Title: OpenStation` (атрибуция, необязательна) — удалить из шаблона.
- ASSUMPTION (принято владельцем 2026-12-01): на быстром пути при неуверенном разборе в «мозг» уходит исходный звук, а не текст офлайн-ASR (качество облачного STT выше) — передавать текст ASR одной веткой в роутере.
- ASSUMPTION: GPT-Live (`/v1/live/sessions`) вне объёма — Realtime покрывает голос в голос — добавить диалектом позже.

## Out of Scope

Реализация реестра устройств и комнат (хаб, этап 4); плагины-провайдеры с исполняемым кодом; хранение диалогов; блокировка по лимиту (`action: block` — только зарезервировано); реестр устройств и UI умного дома (только контракт риска); распознавание говорящего; Яндекс SpeechKit/YandexGPT; GPT-Live; видео и изображения в Live; офлайн-STT для свободной речи.

## Residual risks

| Риск | Принимает | Снижение |
|---|---|---|
| Ключ провайдера на root-устройстве читается плагинами с shell-раннером | user | как платформенный риск `secrets.json` (Phase 2/3) |
| Платные сервисы списывают деньги; лимит только предупреждает | user | счётчик всегда виден; лимит провайдера (OpenRouter `limit` ключа) — на стороне провайдера |
| `http://` в домашней сети: ключ и речь видны в LAN | user | только адреса домашней сети, предупреждение в UI |
| Локальный TTS не уложится в память/CPU станции | agent | HW-B0 до реализации; запасной вариант — облачный TTS по умолчанию |
| Замер HW-B0 на Mi Box 4 может не совпасть со станцией | user | повтор HW-B0s на этапе 7; расхождение > 30 % — пересмотр бюджета |
| Украденный токен приложения одобряет чужой ожидающий запрос подтверждения в окне 30 с | user | нужен запрос, начатый у станции; одноразовость, 30 с, scope действия, аудит с `clientId`; отзыв клиента (платформенный `DELETE clients/{id}`) |
| Владелец снял пометку с опасного устройства — действие без подтверждения | user | предупреждение в UI, аудит, изменение пометки само требует подтверждения |
| API провайдеров меняются (TTS/STT OpenAI отключаются 2027-01-06 и 2027-02-26) | agent | фикстуры с датой; модели — данные профиля, не код |
| «OpenAI-совместимые» серверы расходятся в мелочах | agent | проверка возможностей + фикстуры популярных серверов |
| Подтверждение кнопкой станции недоступно, пока занят модальный контекст (сопряжение); приложение в это время может подтвердить | user | `confirmation_busy` → «Действие отменено»; повтор команды |

## Open Questions

- [x] HW-B0 на Mi Box 4 с повтором на станции — решено владельцем 2026-12-01.
- [ ] Спецификация хаба умного дома (этап 4) обязана реализовать контракт `IDeviceRegistry` (AC-233), пройти его контрактный набор тестов и предоставить комнаты для `station.room` (AC-232). — *blocking активации AC-231/AC-232 в продукте; owner: автор спецификации хаба.*
- [ ] Модели STT/TTS OpenRouter для ручной приёмки (кроме `openai/whisper-large-v3` из документации) — выбираются по `GET /models` во время приёмки. — *non-blocking.*

## Change log

- 2026-12-01 — черновик (revision 0): карта текущего ассистента, внешняя правда, архитектура, AC-201…AC-226.
- 2026-12-01 — revision 1, решения владельца: подтверждение опасных действий двойным нажатием (AC-220) и контракт риска умного дома (AC-229); запасной профиль с фразой `irina` (AC-218); счётчик расхода и дневной лимит-предупреждение (AC-228); `http://` только в домашней сети и исключение SSRF-guard для указанного владельцем link-local адреса (AC-221); голос станции `irina` для ответов с HW-предусловием (AC-227); офлайн-ASR только для команд; текстовый чат с переключателем озвучки (AC-230); приёмка на имитаторах + OpenRouter (§Manual acceptance, особенности OpenRouter в AC-206…AC-209, AC-217); раздел «UI requirements». Контракты платформенной спецификации, которые меняются: `secrets.json` (AC-6), SSRF-guard (AC-2), набор фраз (AC-51, версия 2) — запись в её Change log.
- 2026-12-01 — revision 2, дополнение владельца: локальный быстрый путь простых команд умного дома без LLM (AC-231), комната станции `station.room` (AC-232), контракт `IDeviceRegistry` и фейковый реестр (AC-233), веха B3a, пункты UI 12–13, фразы `home_which_device`, `home_which_room`.
- 2026-12-01 — revision 3, решения владельца: подтверждение опасных команд в приложении на сопряжённом устройстве наравне с кнопкой станции, кроме команд, начатых через API (AC-234); пометки критичности владельца главнее типа и класса, в том числе на быстром пути, изменение — `admin` + подтверждение, аудит (AC-235; заменяет допущение «опасные типы всегда с подтверждением»); `IDeviceRegistry` больше не хранит пометки; HW-B0 на Xiaomi Mi Box 4 с повтором HW-B0s на станции (вехи, HW-чек-лист); допущение «в мозг уходит звук» принято владельцем; UI п. 14–15; маршруты `/api/v1/brain/critical`, `/api/v1/confirm/{id}`.
