виправлено в `c192340`. Оскільки run `c192340` не був release-trigger commit, підписання та публікація були пропущені. Для штатного релізу збільшено `versionCode` до 74 і `versionName` до 0.1.72. Публікація має виконуватися штатним workflow з постійним release keystore у приватному source repo та публічним target `MojaSzkola-releases`. Не вважати поштову авторизацію виправленою: це лише діагностичний UI для збору трьох результатів на реальному акаунті.


## 2026-12-07 — повторний запуск релізу 0.1.72

Після виправлення області видимості callback у `MainActivity.kt` коміт `518fc7d` пройшов `assembleDebug` і `testDebugUnitTest` у GitHub Actions run 47752550398. Попередній release-trigger run 47751197470 завершився помилкою компіляції до підписання APK. Повторно запускається штатна публікація 0.1.72 з актуального `main`; реліз вважається опублікованим лише після перевірки asset у `MojaSzkola-releases`.


## 2026-12-07 — повний OAuth-вхід: обов'язковий Grant та активація Synergia

Аудит LibrusLoginClient.kt проти SimonB50/librusek/src/client/auth.ts і src/client/paths.ts виявив дві пропущені частини реального входу:

- Librusek окремо відкриває GET /OAuth/Authorization?client_id=46 перед POST із логіном/паролем. У MojaSzkola цього GET не було.
- У MojaSzkola Grant був необов'язковим: помилки ковталися через runCatching, після чого успіх визначався за наявністю cookies. Librusek вимагає успішний Grant, а потім виконує Auth/TokenInfo → Auth/UserInfo/{UserIdentifier}. Ця активація користувача в MojaSzkola також була відсутня.

Уточнення до попередніх записів: PerformLogin уже був присутній і виконувався перед Grant; попередня відповідь асистента помилково назвала його відсутнім. Production LibrusAuthenticationTransport уже проходить довірені redirects для звичайного GET Grant. Виправлення не дублює цей механізм: воно робить Grant обов'язковим і відхиляє неуспішну кінцеву відповідь.

Новий login flow:
1. GET /loguj/portalRodzina
2. GET /OAuth/Authorization?client_id=46
3. POST credentials + X-Baner; redirect credential POST залишається ручним
4. GET /OAuth/Authorization/2FA
5. GET /OAuth/Authorization/PerformLogin
6. GET /OAuth/Authorization/Grant з проходженням довірених redirects transport-рівнем
7. GET /gateway/api/2.0/Auth/TokenInfo
8. GET /gateway/api/2.0/Auth/UserInfo/{UserIdentifier}
9. GET /gateway/api/2.0/Me
10. Перевірка session cookies; лише після цього coordinator зберігає сесію

Додані регресійні тести на порядок кроків, authorization warm-up, відмову при Grant 401, ручний redirect credential POST, TokenInfo/UserInfo і захищений /Me. Відповіді синтетичні: вони перевіряють код, але не доводять, що конкретний обліковий запис Librus прийме flow.

### Інструкція реального тесту після штатного підписаного релізу

1. Перед оновленням відкрити активний акаунт і переконатися, що кешовані оцінки, розклад і завдання відображаються. Не запускати ручну синхронізацію безпосередньо перед оновленням.
2. Оновити MojaSzkola штатним in-app updater. Відкрити застосунок без входу/синхронізації й перевірити, що раніше збережені дані показуються з кешу.
3. Виконати «Вийти» для поточного акаунта, не «Видалити акаунт». Logout зберігає запис акаунта та його офлайн-кеш, але очищає сесію.
4. Повторно увійти тим самим логіном і паролем. Не видаляти акаунт і не очищати дані застосунку.
5. Після входу дочекатися автоматичного початкового оновлення, якщо воно запускається формою входу. Якщо не запускається — один раз натиснути ручну синхронізацію.
6. Перевірити оцінки, розклад, завдання, оголошення та пошту. Позитивний результат для пошти — фактичні повідомлення у вхідних, а не HTTP 200 HTML чи порожній список.
7. Якщо вхід не вдався, не повторювати його багато разів: зберегти текст помилки та diagnostics sync/mailbox.

Передати: чи показався кеш після оновлення до входу; чи пройшов повторний вхід; чи завершилася синхронізація; які модулі оновилися/залишилися кешованими; результат inbox та діагностику, якщо пошта знову Unauthorized.


## 2026-12-07 — release 0.1.73

Під час перевірки з'ясовано, що штатний release workflow #903 уже успішно виконав підписання та публікацію версії 0.1.72 з попереднього commit 7a88bad4f9ee8d75e910d68052426ed7dc4e6184. Виправлення повного OAuth handshake з commit a108666eb257fd1a86a5cfcb15fdedd0fbd8af75 до цього релізу не входило.

Для включення саме цих змін збільшено версію до 0.1.73 / versionCode 75. Наступний штатний реліз має збиратися з актуального main, включати повний OAuth handshake, бути підписаним постійним keystore і опублікованим у MojaSzkola-releases. Після публікації перевірити release asset та SHA-256. CI run #904 для a108666 успішний (assembleDebug, testDebugUnitTest); release build для цієї ревізії ще не виконувався.


## 2026-12-07 — результат реального повторного входу та порівняння OAuth redirect chain

Пристрій після повторного входу показав `/Me`, `Auth/TokenInfo` і `Auth/UserInfo` = 200, але поштовий API залишився 401. `refreshToken` = 401; `AutoLoginToken` на Synergia = 404; `/wiadomosci2` і `/wiadomosci3` = 200 із access-denied HTML; `wiadomosci.librus.pl/api/inbox/messages` = 401 навіть із 6 cookies. Це підтверджує окрему поштову відмову, а не відсутність Synergia-сесії.

Порівняння актуального `adrbogacz/WolnaSzkola/src/librus/client.ts` і незалежного `emsi/librus_pyapi` (`0.2.0`, compatibility update 2026-03-28) виявило важливу розбіжність у credential POST redirect:

- WolnaSzkola обробляє `Location` при POST 3xx і робить наступний GET, а також проходить кожен наступний redirect hop до завершення ланцюга (ліміт 10).
- MojaSzkola позначала POST redirect як очікуваний, але виходила з циклу без GET на `Location`. Відповідно, проміжні OAuth redirects і cookies могли бути пропущені. Попередній тест закріплював саме цю помилкову поведінку.
- `librus_pyapi` також явно вимагає завершення OAuth redirect chain та перевіряє наявність `oauth_token` на Synergia перед GET `/wiadomosci3`; після bootstrap очікує cookie домену `wiadomosci.librus.pl` і відхиляє текст `Brak dostępu`.

Виправлено `LibrusLoginClient`: POST залишається manual redirect, але кожен 3xx `Location` тепер проходить через `LibrusRedirectResolver` і виконується як GET; JSON `goTo` продовжує оброблятися окремо. Redirect loop і hop limit збережені. Regression test замінено: він тепер вимагає GET на POST Location перед 2FA/PerformLogin/Grant. Перевірка CI: workflow run #907 (ID 47773278257) для commit `fcadc3e` завершився успішно; job `build` успішний, зокрема крок `Build debug APK and run unit tests`. Кроки підписаного release build і публікації були пропущені, отже цей commit не опублікований як реліз. **Тесту на реальному пристрої після цієї зміни ще не було.** Поштовий handoff не підтверджений; не вважати цю зміну вирішенням проблеми, доки користувач не надасть нову діагностику з пристрою.

Джерела: https://github.com/adrbogacz/WolnaSzkola/blob/main/src/librus/client.ts ; https://github.com/emsi/librus_pyapi/blob/1dfbb98d20ba84b459cb32319d7e273279ee959f/librus_pyapi/__init__.py .


## 2026-12-07 — підготовка релізу 0.1.74

Для включення commit `fcadc3e03644472c3724d9c1216865c21d7affb0` піднято `versionName` до `0.1.74` та `versionCode` до `76`. Зміна OAuth redirect chain має успішний CI: workflow #907, commit `fcadc3e`, job build завершився success. На реальному пристрої ця зміна ще не перевірена; поштовий доступ не підтверджено.

Цей commit документації запускає штатний workflow публікації. Очікувані етапи: `assembleDebug`, `testDebugUnitTest`, підготовка постійного signing keystore із GitHub Secrets, `assembleRelease`, перевірка підпису, створення APK та SHA-256, публікація тегу `v0.1.74` у `servitantgit/MojaSzkola-releases`. Реліз вважати завершеним лише після перевірки workflow success та наявності обох assets у публічному релізі.
