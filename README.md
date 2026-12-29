# Leaderboard Service

Отдельный REST API для [Platformulation](https://github.com/IvanYabl/Platformulation) и [The Last Checkout](https://github.com/IvanYabl/TheLastCheckout) на [сайте портфолио](https://github.com/IvanYabl/portfolio). Сервис хранит попытки, проверяет правдоподобие результатов и рассчитывает места. Клиент сайта и сборки Unity находятся в своих репозиториях.

Java 21 · Spring Boot · Spring JDBC · PostgreSQL 16 · Flyway · JUnit 5 · Testcontainers

## Запуск с Docker Compose

В корне проекта создайте локальный `.env` с непустым `DB_PASSWORD`. Пример первого запуска в PowerShell генерирует случайный пароль, если файла ещё нет.

```powershell
if (!(Test-Path .env)) {
  "DB_PASSWORD=$([guid]::NewGuid().ToString('N'))" | Set-Content .env -Encoding ascii
}
docker compose up -d --build
docker compose logs -f api
```

Можно также скопировать `.env.example` в `.env` и заполнить пароль вручную. После запуска откройте [таблицу Platformulation](http://127.0.0.1:8080/api/v1/games/platformulation/leaderboard). Остановка командой `docker compose down` сохраняет данные в томе. Пароль PostgreSQL задаётся при первой инициализации тома.

Compose публикует только порт API на loopback. Для сайта настройте HTTPS через обратный прокси. В `ALLOWED_ORIGINS` перечисляются полные адреса через запятую без завершающего слеша. По умолчанию разрешены `http://localhost:5173`, `https://ivan-yablunivskyi.com` и вариант с `www`. Для публичного сервера стоит ограничить частоту регистрации и старта забегов на прокси.

## Render Free и Neon Free

[Конфигурация Render](render.yaml) создаёт один веб-сервис Docker во Франкфурте.
База располагается отдельно на Neon. Используйте проект Free без платных дополнений
и рабочее пространство Render без привязанной карты или с отключёнными перерасходами.
При исчерпании бесплатного лимита возможна приостановка работы.

При создании Blueprint укажите четыре переменные из панели подключения Neon.
В `DB_HOST` передайте прямое DNS-имя хоста без протокола и порта,
в `DB_NAME` — имя базы, в `DB_USER` — роль, в `DB_PASSWORD` — пароль роли.
Храните эти значения только на сервере. Профиль `render` проверяет TLS-сертификат
и имя хоста, использует порт Render и освобождает простаивающие соединения.

Автоматическая пересборка при каждом коммите отключена для экономии бесплатных минут.
После развёртывания проверьте `GET /api/v1/games/platformulation/leaderboard`.
Укажите публичный HTTPS-адрес веб-сервиса с окончанием `/api/v1` в
`VITE_LEADERBOARD_API_URL` при сборке портфолио.

## Контракт API

Базовый путь — `/api/v1`. POST принимает JSON. Для защищённых запросов передавайте заголовок `Authorization: Bearer <token>`. Токен выдаётся один раз. В базе остаётся SHA-256 от случайного 256-битного токена. Ник служит для отображения и может повторяться.

| Метод и путь | Токен | Тело запроса или параметры | Успех |
| --- | --- | --- | --- |
| `POST /players` | — | `{"nickname":"Иван"}` | 201 · `{"playerId":"…","token":"…"}` |
| `POST /runs` | да | `{"game":"platformulation","gameVersion":"1.0.1"}` | 201 · `{"runId":"…"}` |
| `POST /runs/{id}/finish` | да | `{"result":3}` | 200 · `{"status":"FINISHED","rank":1,"reason":null}` |
| `GET /games/{game}/leaderboard` | — | `period=all` или `week`, `page=0` по умолчанию | 200 · `page`, `size`, `hasNext`, `entries` |
| `GET /runs/{id}/neighbours` | — | UUID завершённого забега | 200 · `rank`, `entries` с самим забегом и максимум пятью с каждой стороны |
| `DELETE /players/me` | да | без тела | 204 · удаляет игрока, токен и все его забеги |

- Ник содержит от 1 до 24 символов. Допускаются буквы, диакритические знаки, цифры, пробел, точка, дефис и подчёркивание. Пробелы по краям удаляются.
- `gameVersion` можно опустить. Формат версии — до 64 латинских букв, цифр и знаков `._+-`.
- Поддерживаются идентификаторы сайта `platformulation` и `the-last-checkout`, а также `PLATFORMULATION` и `THE_LAST_CHECKOUT`.
- Каждый `FINISHED` занимает отдельное место. Сравнение идёт по результату, затем по более раннему серверному `finished_at`. При совпадении до микросекунды порядок задаёт UUID забега.
- Страница содержит до 20 строк, нумерация мест начинается с 1. `week` учитывает финиши за последние 168 часов и пересчитывает места внутри этого периода. Финиш и соседи показывают актуальное место за всё время в одной игре.

Пример ответа таблицы

```json
{
  "page": 0,
  "size": 20,
  "hasNext": false,
  "entries": [
    {
      "rank": 1,
      "runId": "4b506b3f-7c9f-45bf-b179-0f8f2f5107e1",
      "nickname": "Иван",
      "result": 3,
      "finishedAt": "2026-01-15T11:24:30.491Z"
    }
  ]
}
```

## Отправка результатов из Unity

Запрашивайте `runId` перед началом игры. При новом старте создавайте новый забег. Значение `result` должно быть целым числом JSON.

| Игра | Вызов на клиенте | Проверка на сервере |
| --- | --- | --- |
| Platformulation | В `ShowGameOver()` передать `survivedLevelsCount`. Больше уровней даёт более высокое место. | Ноль допустим. Отрицательные значения и больше одного уровня на каждую полную секунду забега отклоняются. Удержание кнопки выхода в сцене длится 1 с. |
| The Last Checkout | В `BeginEnding()` передать `(long)System.Math.Round(playTime * 1000d)`. Меньшее время даёт более высокое место. | Минимум `CHECKOUT_MIN_MS` (по умолчанию 10 000 мс). Время не может превышать длительность забега по часам сервера более чем на 2 000 мс. |

В The Last Checkout сохранение восстанавливает накопленное время. Сохраняйте с ним исходный открытый `runId` и используйте того же игрока при загрузке. Иначе сервер увидит только время после возобновления игры.

Порог в 10 секунд и допуск в 2 секунды — эвристики. Они отсеивают очевидно невозможные значения. Клиент всё ещё может прислать вымышленное число в допустимом диапазоне. Для подтверждения прохождения потребовались бы дополнительные проверяемые игровые события.

### Ошибки

| HTTP | Значение |
| --- | --- |
| 400 | Неверное тело, UUID, игра, период или номер страницы. Такой запрос не закрывает попытку. |
| 401 | Отсутствует или недействителен токен. |
| 404 | Забег отсутствует, принадлежит другому игроку при финише или ещё не имеет места при запросе соседей. |
| 409 | Повторный финиш уже закрытого забега. |
| 422 | Результат отклонён. Например, `{"status":"REJECTED","rank":null,"reason":"TOO_MANY_LEVELS"}`. |

Возможные причины отклонения — `NEGATIVE_LEVELS`, `TOO_MANY_LEVELS`, `TIME_TOO_SHORT`, `TIME_EXCEEDS_RUN`. Сервер хранит отклонённое значение и время финиша. Строка забега блокируется на время транзакции. При двух параллельных финишах только первый может изменить состояние `STARTED`.

## Пример для PowerShell

```powershell
$api = 'http://127.0.0.1:8080/api/v1'
$player = Invoke-RestMethod "$api/players" -Method Post -ContentType application/json -Body '{"nickname":"Player"}'
$headers = @{ Authorization = "Bearer $($player.token)" }
$run = Invoke-RestMethod "$api/runs" -Method Post -Headers $headers -ContentType application/json -Body '{"game":"platformulation"}'
Start-Sleep -Seconds 2
Invoke-RestMethod "$api/runs/$($run.runId)/finish" -Method Post -Headers $headers -ContentType application/json -Body '{"result":1}'
(Invoke-RestMethod "$api/games/platformulation/leaderboard?period=week&page=0").entries
(Invoke-RestMethod "$api/runs/$($run.runId)/neighbours").entries
```

Удалить созданного в примере игрока вместе с его результатами можно командой `Invoke-RestMethod "$api/players/me" -Method Delete -Headers $headers`.

## Сборка и тестирование

Укажите JDK 21 в `JAVA_HOME`. Maven Wrapper скачает Maven при первом запуске. Для Windows используйте `.\mvnw.cmd` вместо `./mvnw`.

```sh
./mvnw clean verify
```

По умолчанию интеграционные тесты запускают PostgreSQL через JDBC-драйвер Testcontainers (`jdbc:tc:postgresql:16-alpine:///leaderboard`). Нужен работающий Docker. В GitHub Actions после тестов запускается Compose и проверяется HTTP-ответ пустой таблицы.

Для прогона без Docker задайте `TEST_DB_URL` (JDBC URL), `TEST_DB_USER` и `TEST_DB_PASSWORD` для **отдельной тестовой PostgreSQL**. Тесты создают схему `leaderboard_test` и очищают в ней игроков и забеги перед каждым тестом.

Для запуска приложения без Docker задайте переменные окружения `DB_URL` (по умолчанию `jdbc:postgresql://localhost:5432/leaderboard`), `DB_USER` (по умолчанию `leaderboard`) и `DB_PASSWORD`. База должна существовать, роль должна иметь право создавать таблицы. Файл `.env` автоматически читает только Compose.

```sh
./mvnw -DskipTests package
java -jar target/leaderboard-service.jar
```

При старте Flyway применяет [миграции](src/main/resources/db/migration). Правила сортировки находятся в [Game.java](src/main/java/com/ivanyabl/leaderboard/Game.java), проверки результатов — в [ResultPolicy.java](src/main/java/com/ivanyabl/leaderboard/ResultPolicy.java).
