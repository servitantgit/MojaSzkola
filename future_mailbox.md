# future_mailbox.md

> Робоча дорожня карта для відновлення поштової скриньки Librus у MojaSzkola.
> Оновлювати цей файл після кожного дослідження, зміни протоколу, тесту та реального тестування на пристрої.
> Дата створення: 2026-12-06.

## 1. Мета

Забезпечити стабільну роботу поштової скриньки Librus у MojaSzkola:
- отримання вхідних повідомлень;
- перегляд надісланих;
- відповіді на повідомлення;
- коректне відновлення поштової сесії після її втрати.

Пошта має працювати незалежно від того, чи основна сесія Synergia ще чинна. Не можна вважати успішну авторизацію Synergia доказом авторизації поштового сервісу.

## 2. Підтверджені результати користувацьких тестів

Ці результати походять від користувача, який перевіряв застосунки:
- **WolnaSzkola**: підтверджено роботу вхідних, вихідних повідомлень і відповідей. Це головний поведінковий еталон повної пошти.
- **Librusek**: підтверджено роботу читання вхідних повідомлень. Не вважати підтвердженими функції надсилання/відповіді.
- **Kajecik**: оголошення працюють, пошта не працює.
- **dziennikGG**: існує окрема Android/Kotlin реалізація; реальна робота пошти на обліковому записі користувача не підтверджена.
- **eDziennikus**: тест входу не завершений через невідповідність очікуваного типу логіна.

Не підвищувати неперевірені проєкти до статусу робочих еталонів лише на підставі README або наявності коду.

## 3. Діагностика MojaSzkola від користувача

Останній наданий звіт:
- 62 події;
- результат: Librus відхиляє доступ до пошти (Unauthorized).

### 3.1 Основна сесія Synergia

У межах одного звіту:
- `GET /gateway/api/2.0/Me` → 200;
- `GET /gateway/api/2.0/Auth/TokenInfo` → 200;
- `GET /gateway/api/2.0/Auth/UserInfo/{identifier}` → 200.

Це підтверджує доступність відповідних endpoint основної сесії в момент тесту, але не підтверджує поштову авторизацію.

### 3.2 Поштова API

- `GET https://wiadomosci.librus.pl/api/inbox/messages?page=1&limit=80` → 401 з одним cookie `DZIENNIKSID`.
- Повторення з шістьма cookies також → 401.
- `GET https://synergia.librus.pl/gateway/api/2.0/Messages` → 401.
- Проби unread до/після handoff, відкриття `/nowy/inbox` і повторної ініціалізації залишилися 401.
- Тіло відповіді inbox API має 2 байти; не інтерпретувати його без окремого безпечного декодування/класифікації.

### 3.3 Відновлення сесії та сторінки

- `GET /refreshToken` на Synergia → 401, тіло порожнє, токен не отримано.
- `GET /gateway/api/2.0/Auth/AutoLoginToken` → 404.
- `/nowy/inbox` на домені Wiadomości → 200, але це лише доступність HTML-сторінки, не доказ авторизації API.
- `/wiadomosci2` і `/wiadomosci3` на Synergia → 200, але вміст визначено діагностикою як access-denied HTML.
- Передача всіх доступних cookies між хостами не змінила 401.
- У журналі немає підтвердженого успішного проходження повного SSO redirect chain / MultiDomainLogon із кінцевою авторизованою сесією на `wiadomosci.librus.pl`.

### 3.4 Висновок із цього звіту

Проблема не зводиться до кількості cookies або простого копіювання cookies між хостами. Основна сесія Synergia доступна, а поштові endpoint відхиляють запити. Необхідно встановити, як саме створюється окрема поштова сесія, і де переривається її SSO bootstrap.

Не робити висновок, що `/wiadomosci3 → 200` означає успіх. Перевіряти кінцеву адресу, redirect chain, cookies, HTML-маркери відмови та реальний доступ до поштового API.

### 3.5 Новий звіт користувача: 62 події

Додатково підтверджено:
- `/api/inbox/messages` повертає 401 за трьох умов: без cookies, лише з `DZIENNIKSID` та з п'ятьма cookies (`DZIENNIKSID`, `SDZIENNIKSID`, `TestCookie`, `access_denied_login_url`, `oauth_token`).
- `/refreshToken` продовжує повертати 401 із порожнім тілом.
- `/gateway/api/2.0/Auth/AutoLoginToken` на `synergia.librus.pl` повертає 404.
- `/wiadomosci2`, `/wiadomosci3`, `/wiadomosci/5` та `/wiadomosci` повертають 200, але HTML визначено як access-denied.
- `/nowy/inbox` повертає 200 і коротку HTML-сторінку; це не підтверджує активну поштову сесію.
- `/gateway/api/2.0/Messages` також повертає 401.
- У наборі cookies присутній `access_denied_login_url`. Це спостереження, а не самостійне доведення причини відмови.

Отже, додавання cookies до запиту не змінює результат. Відсутній саме коректний стан Synergia OAuth / поштовий SSO handoff.

## 4. Досліджені паралельні реалізації

Посилання є орієнтирами для повторної перевірки; перед перенесенням будь-якої деталі звіряти код із поточною гілкою upstream.

### 4.1 WolnaSzkola — головний еталон

Репозиторій: https://github.com/adrbogacz/WolnaSzkola  
Досліджений файл/ревізія: https://github.com/adrbogacz/WolnaSzkola/blob/061c5b20e6d3cee22aad85e1d75e900f0e052088/src/librus/client.ts

За попереднім аналізом реалізація:
- окремо проходить вхід/OAuth та ініціалізацію пошти;
- виконує OAuth portal flow з ручним проходженням redirects і збереженням cookies;
- після основної авторизації окремо запускає поштовий bootstrap;
- використовує `/refreshToken`, `/Auth/TokenInfo`, `/Auth/UserInfo/{identifier}`, `/wiadomosci2`, `/wiadomosci3` та поштовий API;
- має recovery/handoff кроки, але помилка необов'язкового AutoLoginToken не повинна автоматично зупиняти весь bootstrap.

Користувач підтвердив фактичну роботу received/sent/reply у WolnaSzkola. Саме фактичну послідовність HTTP-запитів і redirect handling треба порівняти з MojaSzkola, не копіюючи код буквально.

### 4.2 Librusek — еталон читання

Репозиторій: https://github.com/SimonB50/librusek  
Файли, які були визначені для дослідження:- https://github.com/SimonB50/librusek/blob/master/src/client/session.ts- https://github.com/SimonB50/librusek/blob/master/src/client/request.ts- https://github.com/SimonB50/librusek/blob/master/src/client/paths.ts

За попереднім аналізом:
- поштову сесію ініціалізує окремо від основної;
- проходить redirect chain вручну;
- у ланцюжку є перехід через MultiDomainLogon на домен Wiadomości;
- перевіряє поштову авторизацію окремим endpoint `https://wiadomosci.librus.pl/api/me`;
- при втраті поштової сесії повторно ініціалізує її та повторює запит обмежену кількість разів.

`/api/me` тут є перевіркою поштової сесії, але не заміною реального запиту inbox. Після bootstrap остаточний критерій працездатності — доступ до потрібного поштового endpoint.

### 4.3 librus_pyapi — додатковий протокольний орієнтир

Репозиторій: https://github.com/emsi/librus_pyapi

Попереднє дослідження вказувало на OAuth flow через portalRodzina, ручне проходження redirects, `/wiadomosci3`, перевірку access-denied відповіді та cookies поштового домену. Це допоміжне підтвердження підходу; поточний стан коду і сумісність із сьогоднішнім Librus потрібно перевіряти безпосередньо перед використанням.

### 4.4 Інші проєкти

- dziennikGG: https://github.com/beniuk1290/dziennikGG
- Kajecik: перевірено користувачем, пошта не працює.Не витрачати час на старі/непідтверджені проєкти, якщо немає нової версії або конкретного нового протокольного матеріалу.## 5. Поточна проблема в MojaSzkolaПопередній огляд `LibrusMessagesClient.kt` виявив ризики, які необхідно повторно перевірити в актуальному коді перед змінами:1. Помилки `refreshOauth()` можуть бути приховані, через що подальші кроки виконуються без чинного результату refresh.2. Помилки `bootstrapWiadomosciToken()` можуть зводитися до загального `outcome=error`, втрачаючи точний етап і HTTP-контекст.
3. `ensureWiadomosci()` може позначати `wiadomosciReady = true` після HTTP 200, навіть якщо тіло `/wiadomosci2` або `/wiadomosci3` є сторінкою відмови.
4. Потрібно перевірити, чи HTTP-клієнт автоматично проходить redirects, чи зберігає проміжні Set-Cookie, чи не втрачаються cookies між redirect hops.
5. Потрібно перевірити, чи cookie jar ізолює cookies за доменом/path і чи не перезаписує однойменні cookies Synergia та Wiadomości.
6. Не можна вважати успішний `/gateway/api/2.0/Me` або `/Auth/TokenInfo` підтвердженням поштової сесії.

Ці пункти — результати попереднього огляду/гіпотези для перевірки, а не твердження про поточний код без повторного читання актуального `main`.

### 5.1 Нова конкретна розбіжність OAuth flow (підтверджена читанням коду)

Порівняння актуального MojaSzkola з `SimonB50/librusek` (`master`) виявило відмінності в login flow:
- `src/client/auth.ts` виконує послідовність: init → GET Authorization → POST credentials із `X-Baner` → 2FA → `PerformLogin` → `Grant` → redirect із Grant.
- `src/lib/http.ts` вимикає автоматичні redirects для запитів. У коментарі зафіксовано конкретну регресію Android/WebView: автоматичне проходження redirect під час login могло виконати `PerformLogin` до явного `Grant`, після чого повторний Grant ламав класичну Synergia-сесію; ознаки — `/refreshToken` і `/wiadomosci3` відповідали `Brak dostępu`, хоча API продовжувала працювати.
- `src/client/session.ts` окремо активує поштову сесію через redirect chain `GET /wiadomosci3` та перевіряє `wiadomosci.librus.pl/api/me`.

У попередньому MojaSzkola:
- не було окремого `GET /OAuth/Authorization/PerformLogin`;
- credential POST не містив `X-Baner`;
- транспорт проходив 3xx redirects для всіх запитів, включно з credential POST.

Це суттєва, кодом підтверджена розбіжність. Вона узгоджується з отриманими симптомами, але ще не доведена як причина до повторного тесту на реальному акаунті.

Джерела:
- https://github.com/SimonB50/librusek/blob/master/src/client/auth.ts
- https://github.com/SimonB50/librusek/blob/master/src/lib/http.ts
- https://github.com/SimonB50/librusek/blob/master/src/client/session.ts
- https://github.com/adrbogacz/WolnaSzkola/blob/061c5b20e6d3cee22aad85e1d75e900f0e052088/src/librus/client.ts

## 6. План наступних змін

Працювати послідовно. Не робити великий рефакторинг до отримання діагностики, яка локалізує переривання.

### Етап A — аудит актуального main

1. Перечитати актуальні `AGENTS.md`, `docs/ARCHITECTURE.md`, `docs/LIBRUS_API_RESEARCH.md`, `LibrusMessagesClient.kt`, транспорт/cookie jar, logger і тести.
2. Звірити WolnaSzkola і Librusek на конкретних ревізіях: точні URL, HTTP method, redirect policy, headers, cookies, referer/origin, послідовність переходів.
3. Скласти порівняльну таблицю фактичних запитів: upstream проти MojaSzkola.
4. Не вважати попередній опис джерел остаточним, доки код не перевірений на конкретній ревізії.

### Етап B — безпечна діагностика SSO

Діагностика має фіксувати:

- correlation/run ID та порядковий номер кроку;
- назву етапу та логічну мітку запиту;
- HTTP method, host, path (без query-параметрів із секретами);
- status code, Location host/path, redirect hop index;
- чи було автоматичне redirect-following увімкнено;
- кількість Set-Cookie та лише безпечні назви/атрибути cookies;
- cookie domain, path, secure, HttpOnly, SameSite за наявності; ніколи не записувати значення;
- cookies, доступні для конкретного запиту: кількість, назви та domain/path match;
- Content-Type, довжину body, класифікацію відповіді (JSON/HTML/empty/other);
- безпечні маркери HTML: login/access-denied/Brak dostępu/MultiDomainLogon;
- кінцевий host/path після redirects;
- результат кожного bootstrap-кроку та причину переходу до наступного;
- результат `wiadomosci.librus.pl/api/me`, якщо endpoint підтверджено актуальним upstream-кодом;
- результат реального inbox probe.

**Заборонено логувати:** значення cookies, Authorization headers, access/refresh/OAuth tokens, паролі, повні URL із секретними query-параметрами, персональні ідентифікатори, адреси користувачів, тему/текст/вміст повідомлень.

Діагностика має бути доступна в Release для добровільного копіювання користувачем, але без секретів. Не використовувати `BuildConfig.DEBUG` як єдину умову ввімкнення безпечного mailbox logger.

### Етап C — виправлення bootstrap

1. Відтворити upstream flow у вигляді явних кроків, а не набору незалежних URL-запитів.
2. Для кожного redirect hop обробляти Location і Set-Cookie до переходу на наступний URL.
3. Перевірити domain/path matching та збереження cookies окремо для кожного host.
4. Розрізняти HTTP 200 з авторизованим вмістом і HTTP 200 із access-denied/login HTML.
5. Не виставляти `wiadomosciReady=true` до успішного завершення поштового bootstrap і позитивного inbox probe.6. `/api/me` використовувати як діагностичну/додаткову перевірку поштової сесії, а не єдину умову готовності.
7. Не робити AutoLoginToken обов'язковим, доки upstream реалізація не підтверджує його обов'язковість для цього flow.8. Не робити безкінечних повторів: один контрольований recovery цикл, потім чітка помилка з діагностикою.
9. Не видаляти працездатний механізм входу Synergia і не змінювати сторонні функції застосунку.
### Етап D — тести

Unit-тести мають покривати:
- повний успішний redirect chain із проміжними Set-Cookie;
- кілька redirects між Synergia та Wiadomości;
- однакові назви cookies на різних доменах;
- cookie domain/path/secure matching;
- 200 + access-denied HTML;
- 200 + login HTML;
- redirect без Location / циклічний redirect / перевищення ліміту;
- refresh 401;
- AutoLoginToken 404;
- поштовий `/api/me` 401 при Synergia `/Me` 200;
- inbox 401 після bootstrap;
- успішний inbox probe;
- витік секретів у діагностичний dump (перевірка, що значення відсутні).

Після змін:
1. запустити всі відповідні unit-тести;
2. запустити повний CI;
3. перевірити Release build та підпис, якщо готується реліз;
4. тільки після цього передати користувачу нову версію для реального тесту;
5. не заявляти, що пошта виправлена, доки користувач не підтвердив роботу на пристрої.

## 7. Критерії успіху

Поштова сесія вважається готовою лише коли:
- bootstrap завершився без access-denied/login HTML;
- redirect chain завершився на очікуваному домені/маршруті;
- потрібні cookies доступні саме для поштового host;
- поштовий API probe повернув успішну відповідь;
- inbox endpoint повернув і розпарсив повідомлення або коректну порожню скриньку.

Для повної функціональності окремо перевірити:
- received;
- sent;
- open/read message;
- reply;
- send message;
- recovery після втрати сесії.
## 8. Робочі правила для майбутніх сесій
- Перед кожною зміною перечитувати цей файл і актуальний код `main`. Файл — карта, а не заміна перевірки репозиторію.
- Після кожної зміни оновлювати розділи «Поточна проблема», «План/статус» і «Історія змін та перевірок».- Записувати commit SHA, CI run URL, результати тестів і фактичний результат пристрою.
- Чітко розділяти: підтверджений факт, спостереження з логів, гіпотезу та невідоме.- Не повторювати невдалі експерименти без нової причини.
- Не створювати ad-hoc APK. Для користувацького тестування використовувати штатний підписаний Release і наявний механізм оновлення.- Не випускати реліз лише тому, що unit-тести зелені: вони не доводять сумісність із реальним Librus.
## 9. Історія змін та перевірок
| Дата | Зміна/подія | Результат |
|---|---|---|| 2026-12-06 | Створено цю дорожню карту на основі попередніх досліджень, поточного звіту з 54 подій та відомих результатів тестування паралельних застосунків | Використовується як робоча карта; наступні етапи фіксуються нижче |
| 2026-12-06 | `e7649cbcc89163a6766aa1ac51ae95851a30803e`: SPA inbox/outbox/sent і probe-запити доповнено браузерним `sort=date:DESC`; Synergia HTML fallback тепер відхиляє login/access-denied замість успішної порожньої папки | Реалізацію змінено; проміжний CI #873 падав на застарілих очікуваннях тестів || 2026-12-06 | `f3c21d89e3dee42046450b1cb15209cadaba5366`: оновлено регресійні тести для точного inbox URL і access-denied HTML | CI #874 успішний: усі unit-тести пройшли. Це не є підтвердженням авторизації на реальному акаунті |
| 2026-12-06 | Оновлено `docs/ARCHITECTURE.md` та `AGENTS.md`, щоб прибрати застарілий опис неповної реалізації та зафіксувати актуальні можливості й обмеження | Документація синхронізована з кодом; живий тест пошти ще не пройдено |
| 2026-12-06 | `f5f661fefb2e0b06812777a6dc849cd536069112`: прибрано скидання вибраного API root під час повторної авторизації в `apiJson`, mailbox recovery та Synergia recovery | Вибраний root залишається незмінним протягом поточного mailbox flow, як вимагає parity contract |
| 2026-12-06 | OAuth parity: `4b4d3a4ddce0af8c8b8330a8468eb98bbb35b469`, `6a91ece5833220421410838d901371f9447b2be4`, `c91aa30033cb4526e7cced85f4ead159688fb820` та відповідні тести | Додано `X-Baner`, обов'язковий `PerformLogin` перед `Grant`; заголовок `X-Baner` не передається далі redirect chain |
| 2026-12-06 | CI #894: https://github.com/servitantgit/MojaSzkola/actions/runs/47678985990 | `build` і `testDebugUnitTest` успішні для коду з manual OAuth redirect; release-публікація не запускалася |
| 2026-12-06 | Manual OAuth redirect: `8f9a4597bc58d9e574bb59cccdc800220115b336`, `8add95070d70db8b89575dcf6462cbe0e2e71d30`, `49b12e5ac73813f0d22185b3c02cb0f15a79b8f8`, `f6c9b2ee46bf6cae97018bfcad6f61afef3bf1a7` та відповідні тести | Credential POST позначається як manual-redirect; його Location не проходиться до явних кроків 2FA → PerformLogin → Grant. Додано regression tests на 302 і порядок кроків |
| 2026-12-06 | `e99aa569685155e99c7fc89fbf7768988ce4b478`: додано regression test, де Gateway стає доступним після re-login, але AutoLoginToken має повторитися на початково вибраному API v2 root | Build і testDebugUnitTest у CI #879 пройшли; workflow ще завершує cleanup на момент запису |

---

**Поточний статус:** пошта MojaSzkola все ще не підтверджена на реальному Librus. Звіт із 62 подій показав 401 на поштовому API незалежно від кількості cookies, `refreshToken` 401, `AutoLoginToken` 404 на Synergia root та access-denied HTML на старих маршрутах. Аудит `Librusek` виявив важливу відмінність OAuth: MojaSzkola пропускала `PerformLogin`, не надсилала `X-Baner` і проходила redirects credential POST до явних OAuth-кроків. Ці відмінності виправлено в `main`; додано тести на повну послідовність та manual redirect. CI для останнього коду commit `f6c9b2ee46bf6cae97018bfcad6f61afef3bf1a7` — run #894 успішний: build і `testDebugUnitTest` пройшли; Release build/publish кроки були пропущені, оскільки це звичайний CI, а не релізний запуск. https://github.com/servitantgit/MojaSzkola/actions/runs/47678985990. Зміни ще не включені в підписаний Release; для реального тесту потрібен окремий штатний реліз. Не вважати пошту виправленою до підтвердження користувачем на пристрої.


## 2026-12-07 — ізольований тест трьох способів поштової авторизації

У main додано тимчасову діагностичну панель у вікні пошти з трьома незалежними кнопками:

1. **OAuth AutoLoginToken** — вибір API root через /Me, refreshToken, /Auth/AutoLoginToken, перехід /loguj/{token}, cookie host-copy і /nowy/inbox.
2. **Legacy MultiDomainLogon / AutoLogon** — ручне проходження redirect chain, починаючи з /wiadomosci2, з фіксацією кожного hop і Set-Cookie. Це перевіряє протокольну гіпотезу з dziennikGG; не вважається підтвердженим успішним flow.
3. **Direct /wiadomosci3** — ручне проходження redirect chain від /wiadomosci3, додаткова перевірка /api/me лише як діагностичного показника.

Після кожного сценарію виконується однакова контрольна перевірка /api/inbox/messages. Кожен запуск створює окремий LibrusCookieJar, початково скопійований зі знімка поточної сесії; жоден тест не змінює основний jar акаунта. Тести read-only: не надсилають повідомлень і не змінюють стан скриньки. У результаті показуються тільки статуси, host/path, назви cookies, HTML/JSON класифікація та кількість розібраних повідомлень. Значення cookies, токени, паролі й тіла відповідей не показуються.

**Що потрібно від реального тесту:** натиснути кожну кнопку окремо та передати три окремі результати. Позитивним результатом вважати не HTTP 200 на HTML-сторінці і не успішний /api/me, а успішний JSON-відгук inbox API з коректним розбором відповіді. На момент додавання функції CI ще виконується, а реальний тест на обліковому записі не проведено. Це діагностична збірка, не реліз пошти.


## 2026-12-07 — підготовка діагностичного релізу 0.1.72

Коміт із трьома незалежними експериментами авторизації `c192340` пройшов `assembleDebug` і `testDebugUnitTest` у GitHub Actions run 47745048198. Попередні CI runs для проміжних комітів завершувалися помилкою через неправильне прокидання callback; помилку виправлено в `c192340`. Оскільки run `c192340` не був release-trigger commit, підписання та публікація були пропущені. Для штатного релізу збільшено `versionCode` до 74 і `versionName` до 0.1.72. Публікація має виконуватися штатним workflow з постійним release keystore у приватному source repo та публічним target `MojaSzkola-releases`. Не вважати поштову авторизацію виправленою: це лише діагностичний UI для збору трьох результатів на реальному акаунті.


## 2026-12-07 — повторний запуск релізу 0.1.72

Після виправлення області видимості callback у `MainActivity.kt` коміт `518fc7d` пройшов `assembleDebug` і `testDebugUnitTest` у GitHub Actions run 47752550398. Попередній release-trigger run 47751197470 завершився помилкою компіляції до підписання APK. Повторно запускається штатна публікація 0.1.72 з актуального `main`; реліз вважається опублікованим лише після перевірки asset у `MojaSzkola-releases`.


## 2026-12-07 — повний OAuth-вхід: обов'язковий Grant та активація Synergia
Аудит LibrusLoginClient.kt проти SimonB50/librusek/src/client/auth.ts і src/client/paths.ts виявив дві пропущені частини реального входу:

- Librusek окремо відкриває GET /OAuth/Authorization?client_id=46 перед POST із логіном/паролем. У MojaSzkola цього GET не було.- У MojaSzkola Grant був необов'язковим: помилки ковталися через runCatching, після чого успіх визначався за наявністю cookies. Librusek вимагає успішний Grant, а потім виконує Auth/TokenInfo → Auth/UserInfo/{UserIdentifier}. Ця активація користувача в MojaSzkola також була відсутня.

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

Commit з версією: `999fc6478664889eeadb81e6fb5c6a084df8485b`. Release-trigger commit: `7da0b2c43df20051b40362de0bbcb54b58d5b943`. Штатний workflow має виконати `assembleDebug`, `testDebugUnitTest`, підготовку постійного signing keystore із GitHub Secrets, `assembleRelease`, перевірку підпису, створення APK та SHA-256 і публікацію тегу `v0.1.74` у `servitantgit/MojaSzkola-releases`. Реліз вважати завершеним лише після перевірки workflow success та наявності обох assets у публічному релізі.

## 2026-12-07 — нова базова специфікація: librus-synergia 0.3.33

### Джерело та фіксація версії

Основний актуальний протокольний орієнтир замінено з попередніх старих клієнтів на:
- PyPI: https://pypi.org/project/librus-synergia/0.3.33/
- upstream repository: https://github.com/MichalZaniewicz/librus-synergia- зафіксована ревізія вихідного коду: 669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c
- Authentication docs: https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/docs/authentication.md
- Messages docs: https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/docs/messages.md- implementation: src/librus_synergia/client.py, src/librus_synergia/const.py.

PyPI attestation підтверджує, що версія 0.3.33 опублікована з вказаної upstream ревізії 2026-11-18. Це актуальний на 2026-12-07 community client, але не офіційний API Librus. Він не є runtime-залежністю MojaSzkola: протокол переноситься в Kotlin незалежно.
### Встановлені факти з upstream коду та документації
1. **Login flow суттєво простіший за поточний MojaSzkola flow.** Upstream виконує:
   - GET https://synergia.librus.pl/loguj/portalRodzina, redirects вимкнені; обов'язково читає Location.
   - GET отриманого Authorization URL на api.librus.pl, redirects вимкнені; цей крок встановлює API-side cookies.   - POST https://api.librus.pl/OAuth/Authorization?client_id=46 з form action=login&login=...&pass=... і browser-like XHR headers з LOGIN_HEADERS.
   - Успішна відповідь POST — JSON з goTo, типовий шлях /OAuth/Authorization/2FA?client_id=46.
   - goTo резолвиться відносно https://api.librus.pl/OAuth/Authorization?client_id=46&response_type=code&scope=mydata; усі подальші Location проходяться вручну як GET, з тим самим cookie jar, максимум 10 hops.   - Після завершення ланцюга обов'язково має існувати oauth_token для synergia.librus.pl.

2. Upstream flow **не виконує як окремі обов'язкові кроки** MojaSzkola PerformLogin → Grant → TokenInfo → UserInfo → /Me. Не можна примусово вставляти ці старі/додаткові кроки у новий flow без окремого доказу. У поточному MojaSzkola це зайві кроки, що можуть ламати послідовність і повинні бути прибрані або винесені з login success path. Після redirect chain перевірка наявності oauth_token — upstream критерій login handshake; захищений /Me можна лишити як окремий тест сесії після handshake, але не як привід змінювати послідовність OAuth.
3. **Headers мають значення.** Upstream використовує Accept, Accept-Language, Cache-Control, Origin, Pragma, Referer, Sec-Fetch-Dest/Mode/Site, User-Agent і X-Requested-With. Поточний Kotlin transport потрібно звірити по кожному заголовку та не додавати зайві заголовки до наступних redirect GET.
4. **DeviceCookie обов'язково зберігати.** Cookie DeviceCookie належить api.librus.pl, має Path=/OAuth і довгий Max-Age (близько року). Якщо snapshot формується лише через cookies для root URL https://api.librus.pl/, cookie буде пропущена. Upstream обходить увесь cookie jar і зберігає allowlisted cookie names разом із domain та path. Вона вважається маркером відомого пристрою і, ймовірно, допомагає уникати captcha/2FA; причинність позначена upstream як ймовірна, не доведена. Перевірити Kotlin snapshot/export/import, щоб DeviceCookie переживала перезапуск і зберігала Path=/OAuth.

5. **Refresh token — це cookie renewal, не OAuth refresh-token grant.** GET https://synergia.librus.pl/refreshToken успішний тільки якщо відповідь HTTP 200 і саме ця відповідь встановила новий oauth_token. HTTP 200 без нового cookie — невдача. Upstream намагається оновити сесію перед запитом після 8 хвилин без активності, а після невдалого refresh не повторює його 30 хвилин. У MojaSzkola реальні логи показували 401 на refresh; це не можна «виправити» прийняттям порожнього 200 або простим перевірянням старого cookie. Треба знайти різницю в початковому cookie jar, DeviceCookie, headers, redirect policy і стані login.
6. **Пошта — окрема сесія.** GET https://synergia.librus.pl/wiadomosci3 запускається з основним cookie jar і встановлює cookies для wiadomosci.librus.pl. Сесія пошти живе окремо і може протухати значно швидше за Synergia.

7. **Brak dostępu має окреме значення.** Upstream документація вказує, що текст Brak dostępu у bootstrap означає, що школа може не мати ввімкненого модуля повідомлень. Це нормальний результат для такого акаунта, а не автоматичний доказ протухлої сесії. У MojaSzkola цей стан потрібно відрізняти від login HTML, помилки SSO та успішного bootstrap.

8. **Recovery пошти має бути вузьким та обмеженим.**
   - На 401/403/інший 4xx (крім 404) від поштового API: один повторний bootstrap /wiadomosci3 і повтор того самого API-запиту.
   - Якщо повтор знову 401 (або bootstrap після нього виявив Brak dostępu/ознаку мертвої основної сесії): один повний login, bootstrap і ще один retry.
   - Після цього зупинитися з класифікованою помилкою; не виконувати циклічні full login.
   - 404 означає відсутній endpoint/mailbox, а не автоматичну причину для re-login. 429/5xx/network/timeout не повинні запускати парольний login без окремої підстави.   - Паралельні mailbox requests мають спільно використовувати один bootstrap/refresh, а не одночасно логінити акаунт.

9. **Endpoints підтверджені документацією та upstream кодом:**
   - GET /api/inbox/unreadMessagesCount   - GET /api/<mailbox>/messages?limit=10[&unreadOnly=1]; відповідь може бути {"data":[...],"total":N} або bare JSON array для окремих mailbox.
   - GET /api/<mailbox>/messages/{id}; відкриття повідомлення позначає його прочитаним.
   - GET /api/me — окрема поштова ідентичність, корисна для діагностики, але не є bootstrap gate.
   - GET /api/outbox/messages
   - recipients: /receivers/types?includeClass=true, /receivers/groups/school-employees?receiverType=..., /receivers/student-subjects, inbox senders та outbox receivers.
   - reply: POST /api/messages/reply, live-confirmed upstream. New message: POST /api/messages, upstream описує request shape, але в документації live-send ще не підтверджено. Не переносити невикористані delete/withdraw/archive/attachment endpoints без окремого дозволу.

### Звірка з MojaSzkola main (стан на початок цього етапу)

Перевірені файли:
- app/src/main/java/pl/mojaszkola/app/protocol/LibrusLoginClient.kt — SHA 33252c7f1b8cfac3f55fb7c4a5a19eeeed365c25.
- app/src/main/java/pl/mojaszkola/app/protocol/LibrusMessagesClient.kt — SHA 4013785b4b052c84ae8f42e607359b35ebcd0542.
- app/src/main/java/pl/mojaszkola/app/protocol/LibrusAuthenticationTransport.kt — SHA 4903509243f117e77e09cc028f6d9f9d53d4496d.
- app/src/main/java/pl/mojaszkola/app/protocol/LibrusCookieJar.kt — SHA 20ee1354afabde859db7a1353be087b72ca6b4a6.

Встановлено читанням коду:
- Kotlin login зараз виконує portal warm-up, окремий authorization warm-up, credential POST, ручне проходження Location/goTo, потім обов'язкові 2FA/PerformLogin/Grant/TokenInfo/UserInfo/Me. Це не відповідає зафіксованому flow librus-synergia 0.3.33.
- LibrusMessagesClient і далі реалізує старий AutoLoginToken handoff / API-root activation flow, тоді як актуальний upstream використовує основну сесію cookie jar + GET /wiadomosci3 bootstrap і контрольований retry.
- Cookie jar окремо трекає cookies поштового домену. Snapshot codec та session persistence ще треба перевірити на фактичне збереження DeviceCookie з Path=/OAuth; на цьому етапі це не позначається ні як наявне, ні як відсутнє.
- Попередня діагностика користувача підтверджує, що /refreshToken відповідав 401, /wiadomosci3 повертав 200 access-denied HTML, а inbox API — 401. Причину цих відмов новий upstream опис пояснює можливими розбіжностями сесії/куків, але не доводить конкретну причину для цього акаунта.

### Затверджені перевірені кроки та пастки

**Вже перевірено і не повторювати без нової причини:**
- різна кількість cookies (0, 1, 5/6) не виправляла 401;
- просте копіювання Synergia cookies у messages host не виправляло 401;
- /api/me або Synergia /Me не доводять доступ до inbox;
- /wiadomosci2, /wiadomosci3, /nowy/inbox з HTTP 200 самі по собі не доводять авторизовану поштову сесію;
- /Auth/AutoLoginToken на перевіреному Synergia root давав 404;
- три експериментальні способи auth у діагностичній панелі не дали успішного inbox JSON;
- попередній OAuth credential POST redirect fix fcadc3e має green CI, але ще не пройшов окремого device test до цього нового протокольного аудиту.

**Пастки нового протоколу:**
- DeviceCookie має Path=/OAuth; root-only cookie snapshot її губить.
- goTo треба резолвити відносно Authorization URL із query response_type=code&scope=mydata, а не довільного root.
- redirect chain треба проходити manual, з одним jar і збереженням Set-Cookie кожного hop.
- Brak dostępu = можлива відсутність модуля в школі, не синонім expired session.
- mail cookie окрема та може протухати незалежно від Synergia.
- голий HTTP 200, порожнє тіло або HTML не дорівнюють успіху JSON endpoint.
- не запускати парольний login при 404/429/5xx/network timeout; recovery має бути обмеженим.
- одна сесія/один cookie jar на акаунт; не ділити jar між дитячими акаунтами.
- не логувати значення cookie, пароль, токен, повний query із секретом або вміст повідомлень.

### Нова дорожня карта реалізації (виконувати послідовно)

**Крок 1 — виправити session persistence до протокольних змін**
- перевірити cookie snapshot/export/import і encryption;
- додати збереження allowlisted DeviceCookie з доменом api.librus.pl та Path=/OAuth;
- додати тести на Path matching, round-trip snapshot та імпорт;
- не змінювати формат збереження так, щоб втрачалися чинні cookies або offline cache.

**Крок 2 — привести Synergia login до upstream 0.3.33**
- portal GET із ручним Location;
- authorization URL GET із Location;
- credential POST з повним набором LOGIN_HEADERS;
- JSON goTo resolve проти authorization URL з scope;
- manual GET redirect chain до terminal response (максимум 10);
- обов'язковий критерій: новий oauth_token на synergia.librus.pl;
- прибрати стару примусову послідовність PerformLogin/Grant/TokenInfo/UserInfo із login handshake, якщо немає незалежного поточного доказу що вона потрібна;
- окремо перевірити /Me після handshake для app session validation, але не вбудовувати це у OAuth redirect sequence.
- Додати тести на кожен проміжний Set-Cookie, 302/303, goTo relative resolution, loop/hop cap, missing oauth_token, captcha marker і повний request header set.

**Крок 3 — виправити refresh lifecycle**
- refresh only after idle threshold / on relevant 401;
- success тільки коли response HTTP 200 і саме response встановив новий oauth_token;
- persist rotated cookies, включно DeviceCookie;
- після невдачі не повторювати refresh безкінечно (cooldown);
- не приймати старий cookie як proof of refresh success.

**Крок 4 — переписати mailbox bootstrap/recovery на актуальний API**
- основна session jar → GET /wiadomosci3;
- класифікувати body: access-to-module denied vs login/expired vs valid bootstrap;
- поштовий API викликати на окремому host із cookie jar, який прийняв Set-Cookie bootstrap;
- 401/403/other 4xx except 404 → один bootstrap + retry;
- повторний 401 → один full login + bootstrap + retry;
- 404, 429, 5xx, network/timeout класифікувати без password-login loop;
- /api/me залишити лише додатковою діагностикою;
- inbox success визначати лише валідним JSON з коректним envelope/list parse; приймати підтверджену bare-array форму для тих mailbox, де вона реально буває.

**Крок 5 — тестова матриця та реальна перевірка**
- unit tests для всіх login, cookie, refresh, bootstrap, retry і error branches;
- regression test на те, що DeviceCookie survives app restart;
- перевірити, що діагностика не містить секретів;
- CI green;- штатний підписаний Release лише після code review і тестів;
- на пристрої спершу перевірити login/refresh та inbox; після позитивного inbox окремо перевірити sent/detail/recipient/reply. Не вважати відправлення нового листа підтвердженим без окремого безпечного тесту.

### Історія цього оновлення
Джерела переглянуті в upstream ревізії 669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c; release metadata 0.3.33 підтверджена PyPI. Цей запис є документаційним аудитом. Код MojaSzkola ще не змінено в межах цього етапу; CI та device result для нового flow ще відсутні.
 
## 2026-12-07 — implementation stage: cookie persistence and current OAuth flow
### Code changes now on main

Latest code/test commit for this stage: 55b714239915f41d188844b75506ec5d141575e0.
- LibrusCookieJar now has clearForNewLogin(): it removes old short-lived session cookies but retains only a valid DeviceCookie for api.librus.pl with Path=/OAuth. This fixes the previous behavior that erased the known-device cookie at every login.
- The encrypted session snapshot already serializes the whole cookie jar, including cookie domain/path/hostOnly/expiry/Secure/HttpOnly attributes. DeviceCookie was not being lost by the snapshot codec; the actual loss was the full cookieJar.clear() at login. A round-trip persistence test now asserts DeviceCookie is restored and is sent only to /OAuth paths.
- ProtocolAuthenticationRequestFactory now requires the Authorization URL obtained from portal Location, validates api.librus.pl + client_id=46 + response_type=code + scope=mydata, and builds the manual portal/auth warm-ups.- Login POST now uses the current browser-like XHR headers from pinned upstream; X-Baner is no longer sent.- LibrusAuthenticationTransport allows the required current headers, uses the pinned Chrome 146 Linux User-Agent, and creates clean GET redirect requests without forwarding Origin, Referer, X-Requested-With or credential form headers.
- LibrusLoginClient now follows portal Location → authorization warm-up → login POST → goTo/Location GET chain (max 10), requires oauth_token on Synergia, and checks /Me separately as a protected data-session validation. The older explicit PerformLogin/Grant/TokenInfo/UserInfo handshake is removed.
- Login detects captcha markers and stops instead of treating a challenge as a valid session.
- Synthetic tests cover portal redirect, authorization warm-up, JSON goTo, POST Location, multiple redirect hops, cookie preservation, missing oauth_token, captcha and protected /Me rejection.
### First CI results and correction

- CI run #928: https://github.com/servitantgit/MojaSzkola/actions/runs/47775944960- Android compile completed; 320 unit tests ran.
- Only failure was an obsolete test expectation that still expected the old Windows User-Agent. The implementation and all other tests, including the new login and mailbox tests, passed in that run.
- Corrected the expected User-Agent in commit 55b714239915f41d188844b75506ec5d141575e0.
- CI for 55b7142 is pending at the time of this note. Do not mark the stage green until that run completes successfully.
### Mailbox protocol implementation now on main

- LibrusMessagesClient no longer runs the old AutoLoginToken/API-root activation hand-off before the real mailbox API.- Initial mailbox access now bootstraps through GET Synergia /wiadomosci3 with the main session jar, then calls the real wiadomosci.librus.pl API.
- Mail API 401/403/other 4xx except 404 gets one bootstrap and retry. A repeated 401 gets at most one saved-credential login, one bootstrap and one final retry. A 403/other 4xx after bootstrap does not start a password-login loop.
- 404, 429, 5xx and network errors do not trigger password login.
- Brak dostępu is classified separately as possible missing school module, not automatically as an expired session.
- Mailbox success requires parseable JSON; list endpoints accept either a JSON array or a data/messages/items array envelope. HTTP 200 HTML and empty body are not accepted as successful mailbox responses.
- refreshToken now counts as successful only for HTTP 200 where the response itself sets oauth_token and the cookie jar contains it. A token-looking response body is not accepted as cookie renewal.
- Unit tests for current bootstrap, retry, repeated 401, no-module and no-password-login cases were included in CI #928 and passed.

### Remaining work and explicit not-yet-verified items

- CI after the User-Agent assertion correction is still pending.
- No real-device test has been performed for the new OAuth flow or mailbox bootstrap/recovery.
- No claim is made that the user's account can currently access the mailbox. Only the on-device inbox JSON result can prove that.
- Verify that DeviceCookie is present after a real login and survives process restart. Synthetic persistence round-trip passes, but the live Librus response has not yet been observed after the new flow.
- Refresh lifecycle still needs idle-time coordination (upstream 8-minute threshold and 30-minute failed-refresh cooldown) outside the strict response validation added here. The current refresh helper is only used during recovery of legacy Synergia message pages; mailbox API recovery uses bootstrap first.
- Add explicit tests for 429/5xx no-relogin behavior and for refresh 200-without-new-oauth-cookie.
- After CI is green, update docs with exact CI result, then continue remaining refresh lifecycle and on-device validation. No release has been created for these new changes.
 
## 2026-12-07 — CI confirmation and next refresh stage

### Confirmed CI and previous release

- CI #929 for commit 55b714239915f41d188844b75506ec5d141575e0 completed successfully: https://github.com/servitantgit/MojaSzkola/actions/runs/47776212866
- The build and all 320 unit tests passed. This confirms the current OAuth flow, DeviceCookie preservation, mailbox bootstrap/recovery implementation and their synthetic tests compile and pass. It does not confirm the user's live Librus account/mailbox.
- The previous normal signed release 0.1.74 was successfully published by workflow #910: https://github.com/servitantgit/MojaSzkola/actions/runs/47774117090. That release contains the earlier credential redirect-chain fix, not the new librus-synergia 0.3.33 implementation.
- No new release has been created for the current protocol rewrite.

### Refresh lifecycle audit

The prior LibrusSessionRefresher accepted an oauth_token-like string from the response body and manually inserted it into the cookie jar. This contradicted the current upstream contract. It has now been changed to:
- accept refresh only for HTTP 200 with oauth_token explicitly present in that response's Set-Cookie metadata and in the current cookie jar;
- ignore token-like response body text;
- wait at least 8 minutes after recorded activity before attempting renewal;
- apply a 30-minute cooldown after a failed refresh;
- serialize concurrent refresh attempts under one per-instance lock.

Code commit: 5742f9eecc22e44247577a7c4e64c6927f0221dc.
Synthetic tests for strict Set-Cookie, idle threshold and cooldown: 8ab7a12dba1433a9d88d227054ebaf64499a7c86.
These two commits were made after CI #929 and have not yet been tested by CI.

### Next required integration

The refresher must be a persistent per-account instance, not recreated for every refreshSession call. Integrate it into AppContainer's account-scoped lifecycle and expose the same refresh action to the mailbox client before mailbox requests. Record activity after successful password login. Remove refresher state when an account is permanently removed. Add tests proving:
- a cold restored account attempts refresh before the next network operation;
- a just-logged-in account does not immediately refresh;
- repeated sync/mail operations share one cooldown and one refresh state;
- separate child accounts never share refresh state.
Do not start a new release until this integration and its CI pass.
 
## 2026-12-07 — refresh lifecycle integration

### Changes now on main

Latest code commit: 37656cb5f230db7ea2ca32750251651cf092d0e8.

- LibrusSessionRefresher now enforces the upstream 8-minute idle threshold and 30-minute failed-refresh cooldown.
- Refresh success requires HTTP 200 and oauth_token in the response's Set-Cookie metadata, with that cookie present in the jar. A token-like body is ignored.
- recordActivity updates idle time without clearing a failed-refresh cooldown. recordSuccessfulLogin updates activity and clears the cooldown.
- AppContainer now holds one refresher instance per account and shares it between account sync and mailbox requests. The refresher is not reconstructed for each call.
- LibrusAuthenticationTransport's onResponse callback updates the account's activity timestamp on every completed HTTP response. The refresher's own transport is excluded from that callback to avoid recursion.
- Successful password login resets the per-account refresh state.
- LibrusMessagesClient now consults the shared refresher before mailbox API operations; if the session was renewed, it bootstraps /wiadomosci3 again before using the mail API.
- Account logout/removal drops the corresponding refresher instance. Child accounts do not share refresh state.
- The no-module result is not cached indefinitely; a later explicit mailbox attempt can check again without triggering a password-login loop.
- Inbox/outbox list requests now use the documented limit=10.

### Regression tests added

- strict Set-Cookie requirement; body token ignored;
- refresh only after 8 minutes idle;
- failed refresh cooldown prevents repeated attempts for 30 minutes;
- 404 does not trigger a second bootstrap or password login;
- 429 and 5xx do not trigger bootstrap or password login;
- 403 after one bootstrap retry does not trigger full login;
- Brak dostępu is a separate no-module result;
- repeated 401 permits exactly one full login and final retry;
- mailbox uses cookies established by /wiadomosci3 on the mail host.

### CI history for this stage

- CI #937 failed at compile because an obsolete refreshOauth call remained after moving recovery to the shared refresher. The unresolved call was removed and the method now uses the shared refresh callback.
- Latest commit 37656cb5 starts CI #948: https://github.com/servitantgit/MojaSzkola/actions/runs/47777153401
- CI #948 is still running. Do not mark the refresh integration green until it completes.
- No new release or real-device test has been done for this protocol rewrite.
 
## 2026-12-07 — CI #948 confirmation and final integration checks

- CI #948 for commit 37656cb5f230db7ea2ca32750251651cf092d0e8 completed the Android compile and unit-test step successfully. The debug APK build and unit tests passed; the release-signing and publish steps were skipped as expected because this was a normal CI run, not a release.
- Run: https://github.com/servitantgit/MojaSzkola/actions/runs/47777153401
- After that green run, two small integration changes were made:
  - automatic saved-credential login now calls recordSuccessfulLogin() so a previous failed-refresh cooldown is cleared after a confirmed new login;
  - refreshSession() uses the cached protocol catalog first and fetches it only if no cached catalog is available, avoiding a catalog network request before every mailbox API operation.
- Latest code commit: dd06ad7745d4aaf887e9c7ecd4c605de645c3ac0.
- CI #951 for the latest commit is running: https://github.com/servitantgit/MojaSzkola/actions/runs/47777302036. Treat the latest two integration changes as unverified until #951 completes.
- No new release or real-device validation has been performed.
 
## 2026-12-07 — CI #951 confirmation

- CI #951 for commit dd06ad7745d4aaf887e9c7ecd4c605de645c3ac0 completed successfully.
- Android compile and unit tests passed; the debug APK was built and uploaded. Release signing and GitHub Release publishing were skipped, so no release was created.- Run: https://github.com/servitantgit/MojaSzkola/actions/runs/47777302036
- This confirms the per-account refresh state, activity callback wiring, cached catalog lookup, and mailbox bootstrap/recovery compile and pass synthetic tests.
- Still not confirmed: real Librus login, DeviceCookie from a live response, refreshToken response behavior, mailbox bootstrap, and actual inbox JSON on the user's account. A signed test release is still required for device verification.
 
## 2026-12-07 — forced refresh after protected API 401
The current idle refresh policy had one remaining protocol gap: a request can receive HTTP 401 before the 8-minute idle threshold. In that case the upstream client should try refreshToken immediately, while still respecting the 30-minute failed-refresh cooldown.

Implemented on main:
- LibrusSessionRefresher.refresh(gatewayUrl, force=true) bypasses only the idle threshold; it does not bypass the failed-refresh cooldown.- LibrusAuthenticationCoordinator.refreshSession(force=true) dispatches to a dedicated forced-refresh action.
- AppContainer uses forced refresh after a confirmed protected API 401; ordinary sync and mailbox preflight continue to use idle-only refresh.
- LibrusMessagesClient requests idle-only refresh before mailbox operations and forced refresh for a denied legacy Synergia page.
- Added tests for forced refresh dispatch and for forced refresh still respecting the 30-minute cooldown.
Latest code/test commit: c755b20351f28dd5c420d10bce2185f5faf70252.
CI #961 is running: https://github.com/servitantgit/MojaSzkola/actions/runs/47777738355
This forced-refresh extension is not yet CI-confirmed and has not been tested on a real device. No release has been created.
 
## 2026-12-07 — final source audit corrections before release
A second line-by-line audit of the pinned upstream implementation found three details that need to be reflected before creating a test release:

1. Upstream persists API-domain cookies by domain and name, not just DeviceCookie: api.librus.pl keeps DeviceCookie, DZIENNIKSID and SDZIENNIKSID. The current clearForNewLogin() preserves DeviceCookie but drops the two API-side companion cookies. Update it to preserve all three API-domain cookies with their exact paths, while clearing old Synergia and messages-domain session cookies so an old oauth_token cannot make a failed new login look successful.
2. Upstream refresh policy has two triggers: idle for 8 minutes OR session age of 2 hours. The current Kotlin policy implements the 8-minute idle threshold and 30-minute failed-refresh cooldown, but not the 2-hour age-based refresh. Add a last successful login/refresh timestamp and refresh when either threshold is reached. A cold restored process should refresh once because its in-memory age timestamp is unknown.3. Upstream checks captcha markers on the credential POST response and each OAuth redirect response, not on the authorization warm-up response. Remove captcha scanning from the warm-up body to avoid rejecting a normal authorization page that merely loads captcha-related scripts.

Pinned source evidence:
- const.py: PERSISTED_COOKIE_NAMES includes DeviceCookie, DZIENNIKSID and SDZIENNIKSID for api.librus.pl.
- const.py: SESSION_IDLE_REFRESH_SECONDS=8*60, SESSION_REFRESH_AFTER_SECONDS=2*3600, REFRESH_RETRY_AFTER_SECONDS=30*60.
- client.py: _async_login_handshake reads the authorization warm-up body only to free the connection; captcha detection runs on login form response and OAuth redirect chain.

These are confirmed source-level facts, not yet live observations for the user's account. Implement these corrections and tests before release. CI #961 is still running for the forced-refresh change; no new release has been created.
 
## 2026-12-07 — source-audit corrections implemented

Latest implementation commit: 290928f224088f3e0a6855f2cac4cd1209f4e1d6.

- clearForNewLogin() now retains api.librus.pl DeviceCookie (Path=/OAuth) and API-domain DZIENNIKSID/SDZIENNIKSID companions, preserving their original paths; stale Synergia and messages-domain session cookies are cleared. Login and encrypted persistence tests cover the API companions.
- Refresh policy now uses both upstream triggers: 8 minutes idle OR 2 hours since the last successful login/refresh. A cold restored process with unknown in-memory session age refreshes before use. The 30-minute failed-refresh cooldown remains in force.
- Forced refresh after a protected API 401 bypasses the idle/age thresholds but still respects the failed-refresh cooldown. Ordinary sync and mailbox preflight use the normal thresholds.
- Captcha scanning was removed from the authorization warm-up response. It remains on the credential POST and OAuth redirect responses, matching upstream.
- Added tests for two-hour age renewal with recent activity, API cookie persistence, and a captcha-related script on the warm-up page that must not block login.

CI #972 for 290928f is running: https://github.com/servitantgit/MojaSzkola/actions/runs/47778285176
The current source-audit corrections are not CI-confirmed or device-tested yet. No release has been created.
 
## 2026-12-07 — CI #972 confirmation

- CI #972 for commit 290928f224088f3e0a6855f2cac4cd1209f4e1d6 completed the Android compile and unit-test step successfully.
- The debug APK build/upload step succeeded. Release signing, signature verification and publishing were skipped because this was a normal CI run.
- Run: https://github.com/servitantgit/MojaSzkola/actions/runs/47778285176
- This green run includes the API companion-cookie preservation, 8-minute idle OR 2-hour age refresh, 30-minute failed-refresh cooldown, forced refresh after protected 401, and captcha warm-up correction, with their synthetic tests.
- No new release or real-device validation has happened yet. Next planned step is a normal signed 0.1.75 release for device testing, only after the release workflow itself verifies the signing key and published assets.
 
## 2026-12-07 — release candidate 0.1.75

CI #972 passed for the implementation commit 290928f. The latest source-audit corrections are included in main. Version metadata is now versionCode 77 / versionName 0.1.75.

Release intent: publish the normal signed Android release to the public MojaSzkola-releases repository using the existing release workflow. This is for real-device validation through the app's in-app updater; it is not an ad-hoc/debug APK.

Device verification is still outstanding. The release must not be described as a working mailbox until the user tests login, refresh and receives a parsed inbox JSON response. Any 401/403/Brak dostępu diagnostic must be recorded and compared against this roadmap.
 
## 2026-12-07 — release 0.1.75 published

- Version: 0.1.75
- versionCode: 77
- Public releases repository: servitantgit/MojaSzkola-releases
- Tag: v0.1.75
- Release workflow #979 completed successfully: https://github.com/servitantgit/MojaSzkola/actions/runs/47778897826
- Debug build and unit tests passed.
- Permanent release signing key was prepared successfully.
- Signed release APK built successfully.
- jarsigner signature verification passed.
- Public releases repository credential check passed.
- GitHub Release publishing step succeeded. The workflow uploaded mojaszkola-0.1.75.apk and mojaszkola-0.1.75.apk.sha256.

This is the normal signed release intended for the in-app updater. It contains the current OAuth flow, API cookie preservation, idle/age/forced refresh policy, and the Wiadomosci bootstrap/recovery changes.

### Device test is now the next gate

No real-device mailbox result exists yet. The user must update through the app and test the mailbox. A successful login or HTTP 200 HTML page is not enough; success requires a parsed JSON inbox response and actual messages (or a valid empty-list JSON if the inbox is genuinely empty). Record the full redacted diagnostics and do not repeat already completed synthetic tests.


## 2026-12-07 — пошта підтверджена користувачем; тестовий UI прибрано

**Результат реального тесту на пристрої:** користувач підтвердив, що пошта тепер працює: отримані та надіслані повідомлення завантажуються. Це перше пряме підтвердження роботи inbox і outbox на його обліковому записі. Попередні записи про те, що пошта не підтверджена, історичні й більше не описують поточний стан.

За запитом користувача прибрано тимчасову панель «Тест способів авторизації пошти» з трьома кнопками:
- OAuth AutoLoginToken;
- Legacy MultiDomainLogon;
- Direct Wiadomosci3.

Прибрано UI кнопок і результатів експериментів, callback-и через MainActivity/SchoolDashboardContent, метод runLibrusMailboxAuthExperiment() та окремий клас LibrusMailboxAuthExperiment.kt. Основний робочий механізм пошти, inbox/outbox, відкриття повідомлень, відповіді та відправлення не змінювалися.

Зміни послідовно зафіксовано в комітах:
- MailboxContent.kt: b264398deadd1e6efa1faaab0f0a2eebcd84df92
- SchoolDashboardContent.kt: f2d954e42d5992495d063b13af3cf14e09f3c2d3
- MainActivity.kt: 3066dfd705b59111cf1a6dffdb15918c1f2add39
- AppContainer.kt: dd29b52273e7e8423dc9f26998eba7316de4c02a
- LibrusMailboxAuthExperiment.kt deleted: b1fc51cbae48014d99b72c600ccd922372ac918b

Після цих змін потрібен CI, щоб підтвердити компіляцію та тести. Це UI-cleanup commit set, не новий реліз; робочий поштовий протокол не чіпали.
