# Подпись release `launcher-next`

Release-keystore форка лежит **вне репозитория** (резервная копия — у владельца: потеря ключа ломает обновление поверх). В репозитории — только SHA-256 отпечаток сертификата.

Переменные окружения (все четыре обязательны для `assembleRelease`; запасной подписи debug-ключом нет):

- `OPENSTATION_KEYSTORE_PATH` — путь к keystore;
- `OPENSTATION_KEYSTORE_PASS` — пароль хранилища;
- `OPENSTATION_KEY_ALIAS` — алиас ключа;
- `OPENSTATION_KEY_PASS` — пароль ключа.

Без них `./gradlew assembleRelease` падает на `:app:checkReleaseSigning` с сообщением, называющим недостающие переменные.

## Отпечаток форка

`launcher-next/signing/release-cert.sha256` — SHA-256 сертификата release-ключа (hex, один токен). Файла пока нет (P1: ключ ещё не создан владельцем); до его появления `scripts/build_firmware.ps1 -Launcher next` отказывает с понятной ошибкой. После создания ключа:

```
keytool -list -v -keystore <keystore> -alias <alias>   # строка "SHA256:"
```

записать значение в `release-cert.sha256` и закоммитить.

## Проверка подписанта

`tools/launcher_build/verify_apk_signer.py --mode next|legacy --apk <apk>` (его вызывает `build_firmware.ps1`): для `next` отказ при `CN=Android Debug`, ключе CI (`CN=OpenStation CI`) и несовпадении отпечатка; для `legacy` — печать подписанта и предупреждение о debug-ключе.

## CI

CI создаёт одноразовый keystore (`CN=OpenStation CI (disposable)`) в задаче и собирает release этим ключом; APK не публикуются. Секретов CI не использует.
