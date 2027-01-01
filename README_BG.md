# APK Преводач BG

Android приложение за превод на APK ресурси към девет езика: български, английски, гръцки, руски, украински, виетнамски, китайски (опростен), италиански и испански.

## Как работи новият поток

1. Android приложението избира локален APK от телефона.
2. APK се изпраща с удостоверяване към Cloudflare Worker.
3. Worker съхранява временно файла в **частен Cloudflare KV namespace** (без R2) и стартира GitHub Actions.
4. GitHub Actions декодира APK с Apktool, превежда XML/Smali низовете, сглобява и подписва резултата.
5. Резултатът се връща в частния KV и приложението го изтегля директно на телефона.
6. Входният и изходният файл изтичат автоматично след 24 часа. Не се качват като GitHub Actions artifacts.

**Важно:** GitHub хранилището съдържа публичен програмен код. Самите APK файлове за превод и резултатите не се записват в хранилището и не се публикуват като artifacts. Достъпът до файловете е през защитени Worker endpoints.

## OPUS-MT интеграция (клон за тестване)

В клона `opus-text-api-prototype` е добавен защитен текстов endpoint `POST /api/opus/translate`. Android клиентът `OpusMtClient` може да го тества директно. GitHub Actions workflow `translate-rebuild-sign.yml` вече използва новия `tools/translate_decoded_opus.py`: APK се декомпилира в Actions, извлечените текстове се изпращат към Worker на пакети до 32 низа, OPUS превежда руски → английски → избран език, а Actions прилага преводите, сглобява и подписва APK. Само текстовете минават през OPUS endpoint-а.

За реална работа са задължителни следните настройки в Cloudflare Worker:
- Secret `HF_TOKEN` — Hugging Face токен с разрешен inference.
- Secret `JOB_SECRET` — същият ключ, който GitHub Actions използва за вътрешните job endpoints.
- Variable `GITHUB_BRANCH=opus-text-api-prototype`, докато се тества този клон. Ако остане `main`, Worker ще стартира стария workflow от main.
- Worker трябва да бъде публикуван (Deploy), за да влязат в сила промените в `src/index.js`.

GitHub Actions repository secrets трябва да съдържат `WORKER_URL` и `JOB_SECRET` със съответните стойности. Никога не поставяй токени в кода или в чата.

**Оставащо ограничение:** приложението все още изпраща избрания APK към частния Worker за обработка от GitHub Actions. Извличането, прилагането, сглобяването и подписването още не са локални на телефона. Това е OPUS интеграция в съществуващия защитен cloud pipeline, а не завършената локална архитектура, при която от телефона се изпращат само извлечени текстове. Не сливай към `main`, преди Cloudflare настройките, OPUS тестът и реален APK end-to-end тест да преминат успешно.

## Еднократна настройка на Cloudflare (без R2)

Нямам достъп до Cloudflare акаунта, за да създам namespace, да добавя secrets или да публикувам Worker вместо собственика на акаунта. Тези действия трябва да се изпълнят в Cloudflare Dashboard:

1. Workers & Pages → KV → Create namespace. Име например `APK_PREVODACH_JOBS`.
2. Отвори Worker `apk-prevodach-bg` → Settings → Bindings → Add → KV namespace.
   - Variable name: `JOBS`
   - KV namespace: `APK_PREVODACH_JOBS`
3. В Worker → Settings → Variables and Secrets добави следните **Secrets**:
   - `APP_API_KEY`: дълъг случаен ключ, който ще въведеш и в приложението. Не го публикувай.
   - `JOB_SECRET`: отделен дълъг случаен ключ, който ще добавиш и като GitHub Actions repository secret.
   - `GITHUB_TOKEN`: Fine-grained GitHub token с достъп само до това хранилище и Actions: Read and write.
   - `GITHUB_REPOSITORY`: `ReksWatchfaces/APK-Prevodach-BG` (може да е обикновена променлива).
   - `GITHUB_BRANCH`: `main` (може да е обикновена променлива).
4. Публикувай Worker с актуалния код от `src/index.js` (Deploy).
5. Провери `https://apk-prevodach-bg.reks1976bulgaria.workers.dev/health`. Очаквано: `storage: "private-kv"`, `dispatch_configured: true`, `auth_configured: true`.

## Еднократна настройка на GitHub Actions

В GitHub → Settings → Secrets and variables → Actions → New repository secret добави:

- `WORKER_URL` = `https://apk-prevodach-bg.reks1976bulgaria.workers.dev`
- `JOB_SECRET` = същата стойност като Worker secret `JOB_SECRET`.

Не добавяй GitHub token в Android приложението. Не изпращай тайни в чат или commit.

## Използване

1. Инсталирай последния APK на приложението.
2. Въведи стойността на Worker secret `APP_API_KEY` в полето „Частен API ключ“ (запазва се локално на телефона).
3. Избери целеви език и APK файл.
4. Натисни „Преведи APK“ и изчакай обработката. При успех приложението ще поиска къде да запише готовия APK.

Текущият вариант приема APK до около 18 MB заради ограничението на KV стойността след Base64 кодиране. Използвай само APK файлове, които имаш право да модифицираш.

## Известни ограничения

- Преводът е автоматичен и изисква проверка от човек; не всички низове в Smali са непременно потребителски текст.
- Ако не са зададени постоянни signing secrets, workflow подписва с временен ключ. Така резултатът може да се инсталира, но няма да може да актуализира версия, подписана с различен ключ. За постоянен подпис добави `APK_SIGNING_KEYSTORE_BASE64`, `APK_SIGNING_STORE_PASSWORD`, `APK_SIGNING_KEY_ALIAS` и `APK_SIGNING_KEY_PASSWORD` като GitHub Actions secrets.
- Cloudflare KV не е R2. Файловете са достъпни само през Worker API с ключове; KV записите имат срок 24 часа.
