# Автоматические релизы

GitHub Actions запускает Checks для push в `main` и pull request. В `main` повышение
версии запускает параллельную подготовку подписанного APK. Публикация ждёт успешной
сборки, линтера, JVM-проверок и всех обязательных Android-наборов из того же прогона.
GitHub Release получает тег `vX.Y.Z`, APK, SHA256SUMS, update.json и заметки из CHANGELOG.

## Подпись и обновления

Application ID остаётся `com.mjreader`. Для ранних 0.x-сборок сохраняется сертификат,
которым подписаны уже установленные APK. Его публичный SHA-256 зафиксирован в
`docs/release-certificate.sha256`; приватный ключ в Git не хранится.

Сертификат унаследован от первоначальных development-сборок. CI собирает вариант
`release` с `debuggable=false`, но это не настройка публикации в Google Play.
Обычные выпуски, включая 0.x, публикуются с меткой Latest, без Pre-release.
Предварительный выпуск нужно обозначать отдельно, а не выводить его тип из номера 0.x.
Менять ключ ради названия сертификата нельзя: это нарушит
обновление существующих установок. Миграцию подписи нужно проектировать отдельно.

## Однократная настройка GitHub Secrets

В Settings → Secrets and variables → Actions должны быть четыре repository secrets:

| Secret | Значение |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64 существующего keystore |
| `ANDROID_KEYSTORE_PASSWORD` | Пароль хранилища |
| `ANDROID_KEY_ALIAS` | Alias ключа |
| `ANDROID_KEY_PASSWORD` | Пароль ключа |

Ключ не должен попадать в issue, чат, artifact или лог. GitHub хранит secrets зашифрованными.
Workflow восстанавливает keystore только во временном каталоге runner с закрытыми правами
и удаляет его после шага. Pull request проверки не получают secrets подписи.

Обычная сборка debug не требует этих секретов. Локальный `assembleRelease` без переменных
может собрать unsigned APK; скрипт упаковки и workflow никогда его не публикуют.

## Выпустить версию

1. Обновите `VERSION_NAME` и увеличьте `VERSION_CODE` в `version.properties`.
2. Добавьте раздел `## [X.Y.Z] — YYYY-MM-DD` в `CHANGELOG.md`.
3. Проверьте изменения и отправьте коммит в `main`. Следите за прогоном Checks этого коммита.
4. После успеха GitHub опубликует выпуск и создаст тег. Повторный прогон уже опубликованной
   версии пропускает публикацию.

Сборка debug APK и запуск двух эмуляторов идут параллельно. Эмуляторы берут один
общий комплект app/test APK текущего прогона и запускают `smoke,catalog,search` и
`motion,updates`. Полные `visual,adaptive` доступны через ручной Checks с `full_ui=true`.
Подписанный APK пакуется отдельно в том же прогоне, проверяются подпись, идентификатор
и версия приложения. Упаковка также проверяет лимит 32 МиБ для обновления с уже
установленных версий. После проверок задача публикации сверяет SHA-256 и привязку тега
к SHA коммита. Файл `update.json` содержит версию, точный URL, размер и SHA-256 APK
для встроенной проверки обновлений.

## Локальная проверка подписанного APK

Передайте `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`
и `ANDROID_KEY_PASSWORD` через окружение из вашего защищённого хранилища.

```sh
./gradlew assembleRelease
python3 scripts/package-release.py
```

Скрипт сверяет сертификат, versionName/versionCode, отсутствие `debuggable` и тестовых
секретов/книг. Готовые файлы находятся в `dist/release/`, который исключён из Git.

## Если workflow упал

- Откройте failed job и его artifacts: lint HTML, Android logs/JUnit, screenshots.
- Нет signing secret: настройте четыре значения и перезапустите упавшие задачи Checks.
- Не совпала подпись: проверьте исходный keystore. Не меняйте ожидаемый fingerprint,
  чтобы просто заставить проверку пройти.
- Ошибка версии или исходников: исправьте в новом коммите. Если версия ещё не опубликована и тег свободен, можно повторить выпуск с этой версией.
- Уже опубликованный релиз не перезаписывается. Новый APK получает новую версию.
- Если загрузка assets оставила draft release, сначала проверьте его состояние и SHA тега;
  не удаляйте опубликованные релизы или теги автоматически.

Документация: [GitHub Secrets](https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/use-secrets),
[GitHub CLI Releases](https://cli.github.com/manual/gh_release_create),
[Android app signing](https://developer.android.com/studio/publish/app-signing).

## OTA updates

The app reads `update.json` from the latest published release. If that asset is missing, it falls back to the releases list, which also includes prereleases. Older MJReader versions still use the releases list and require GitHub's asset `digest` (`sha256:`). Keep tags `vX.Y.Z`, asset names `MJReader-X.Y.Z.apk`, application ID and signing identity stable, and increase the version code. Publication remains gated by the required CI checks. Existing installations predating OTA support need one manual APK update. Subsequent updates can be downloaded from Settings → Updates and confirmed in Android's installer.
