# APK Преводач BG

Android приложение за подготовка на APK локализация на български.

## Текущо състояние
- Android интерфейсът позволява избор на APK и език.
- Добавен е облачен workflow за декодиране на APK с Apktool, включително Smali, и генериране на отчет.
- **Преводът на XML/Smali, повторното сглобяване и подписването още не са завършени.** Не използвай този workflow като готов преводач.

## Облачно декодиране (междинна разработка)
В GitHub отвори Actions → **Cloud APK Decode and Smali Analysis** → Run workflow.
Подай HTTPS директен линк към APK (не линк към страница за сваляне). Файлът трябва да е до 200 MB. Резултатът е artifact **APK-Decode-Report**, който съдържа декодирания проект и отчет.

Важно:
- Изпращай само APK файлове, които имаш право да модифицираш.
- APK се обработва временно в GitHub Actions и artifact-ът се пази 1 ден.
- Линкът трябва да е HTTPS и да позволява директно изтегляне.
- Този етап не качва APK автоматично от телефона и не връща инсталационен APK.

Следващи етапи: безопасен превод на Android XML ресурси и Smali `const-string`/`const-string/jumbo`, проверки на placeholders/форматиране, повторно сглобяване и подписване.


## Свързване на Worker с GitHub Actions (без R2)

Worker API вече има endpoint `POST /api/jobs`, който подава заявка към workflow `Translate and rebuild APK`. За да работи, в Cloudflare → Workers & Pages → apk-prevodach-bg → Settings → Variables and Secrets добави следните **Secrets**:

- `GITHUB_TOKEN`: Fine-grained GitHub token само за това repository, с Repository permissions → Actions: Read and write (и Contents: Read).
- `GITHUB_REPOSITORY`: `ReksWatchfaces/APK-Prevodach-BG` (може да е обикновена променлива).
- `TRANSLATE_URL`: HTTPS адрес на LibreTranslate-съвместим API.
- `APP_API_KEY`: дълъг случаен ключ, който клиентът трябва да изпраща като `Authorization: Bearer <ключ>`.
- По желание `GITHUB_BRANCH`: `main`.

Не поставяй GitHub token или API ключ в публичния Android код и не ги изпращай в чат. След записване на secrets провери `/health`: `dispatch_configured` и `translation_configured` трябва да са true.

### Ограничение на текущия етап
Workflow-ът приема директен HTTPS URL към APK, а не файл от Android picker. Затова изборът на локален APK в приложението все още не го качва към обработващия механизъм. Необходим е безопасен начин за временно подаване на файла без R2; не използвай публични линкове към лични APK файлове, освен ако си съгласен те да са достъпни за всеки, който има линка. Следва да се добави upload/временен вход и свързване на Android интерфейса.
