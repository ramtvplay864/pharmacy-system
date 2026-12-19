# Архитектура: Аптека

## 1. Что делает система

Аптека принимает заказы на лекарства от покупателей и сообщает, когда заказ создан.

**Основной сценарий:** покупатель создаёт запись «заказ» → Gateway передаёт запрос в orders-service → сервис проверяет покупателя в customers-service, сохраняет запись в PostgreSQL и отправляет уведомление.

## 2. C4 Level 1 — Context

```mermaid
C4Context
    title Уровень 1. Context — Аптека
    Person(user, "Покупатель", "Пользуется системой через браузер или приложение")
    System(sys, "Аптека", "Аптека принимает заказы на лекарства от покупателей и сообщает, когда заказ создан.")
    System_Ext(ext, "Платёжный сервис", "Внешняя система для уведомлений")
    Rel(user, sys, "Создаёт и просматривает: заказы", "HTTPS")
    Rel(sys, ext, "Отправляет уведомления", "HTTPS")
    UpdateLayoutConfig($c4ShapeInRow="3", $c4BoundaryInRow="1")
```

## 3. C4 Level 2 — Container

```mermaid
C4Container
    title Уровень 2. Container — Аптека
    Person(user, "Покупатель")
    System_Boundary(sys, "Аптека") {
        Container(gw, "API Gateway", "nginx 1.27", "Единая точка входа: маршруты, лимит, балансировка")
        Container(people, "customers-service", "Java 21, Spring Boot", "Покупатели: CRUD")
        Container(main, "orders-service", "Spring Boot, 2 экземпляра", "Заказы: CRUD, кэш")
        Container(notify, "notify-service", "Java 21, Spring Boot", "Уведомления, пишет в лог")
        ContainerDb(db, "PostgreSQL", "postgres:16", "Таблицы customers и orders")
        ContainerDb(cache, "Redis", "redis:7", "Кэш списка, TTL 30 с")
    }
    System_Ext(ext, "Платёжный сервис")
    Rel(user, gw, "Запросы", "HTTP :8080")
    Rel(gw, people, "/api/customers", "HTTP :8080")
    Rel(gw, main, "/api/orders", "HTTP :8080")
    Rel(main, people, "Проверяет, что покупатель существует", "HTTP :8080")
    Rel(main, notify, "POST /notify", "HTTP :8080")
    Rel(people, db, "SQL", "TCP :5432")
    Rel(main, db, "SQL", "TCP :5432")
    Rel(main, cache, "GET / SET", "TCP :6379")
    Rel(notify, ext, "Уведомление (имитация)", "HTTPS")
    UpdateLayoutConfig($c4ShapeInRow="3", $c4BoundaryInRow="1")
```

## 4. C4 Level 3 — Component

```mermaid
C4Component
    title Уровень 3. Component — orders-service
    Container(gw, "API Gateway", "nginx")
    Container_Boundary(api, "orders-service") {
        Component(ctrl, "OrderController", "Spring Web", "Маршруты /health и /orders")
        Component(jdbc, "JdbcTemplate", "Spring JDBC", "SQL-запросы к таблице")
        Component(cachec, "StringRedisTemplate", "Spring Data Redis", "Кэш списка")
        Component(client, "RestClient", "Spring Web", "Вызовы других сервисов")
    }
    ContainerDb(db, "PostgreSQL", "postgres:16")
    ContainerDb(cache, "Redis", "redis:7")
    Container(people, "customers-service", "Spring Boot")
    Container(notify, "notify-service", "Spring Boot")
    Rel(gw, ctrl, "HTTP")
    Rel(ctrl, jdbc, "Читает и пишет")
    Rel(ctrl, cachec, "Проверяет кэш")
    Rel(ctrl, client, "Вызывает")
    Rel(jdbc, db, "SQL")
    Rel(cachec, cache, "GET / SET")
    Rel(client, people, "GET /customers/id")
    Rel(client, notify, "POST /notify")
    UpdateLayoutConfig($c4ShapeInRow="3", $c4BoundaryInRow="1")
```

## 5. Путь запроса

```mermaid
sequenceDiagram
    actor U as Покупатель
    participant G as Gateway (nginx)
    participant M as orders-service
    participant P as customers-service
    participant D as PostgreSQL
    participant R as Redis
    participant N as notify-service
    U->>G: POST /api/orders
    G->>M: POST /orders
    M->>P: GET /customers/1
    P-->>M: 200 (найден)
    M->>D: INSERT INTO orders
    M->>R: DEL кэш списка
    M->>N: POST /notify
    M-->>G: 201 Created
    G-->>U: 201 + JSON
```
## 6. Роли компонентов

| Компонент | Технология | Роль |
|---|---|---|
| API Gateway | nginx 1.27 | Единая точка входа на порту 8080: маршрутизация запросов, ограничение частоты запросов и балансировка нагрузки. |
| customers-service | Java 21, Spring Boot, Spring JDBC | Управляет покупателями: предоставляет CRUD API, сохраняет данные в PostgreSQL и проверяет существование покупателя для orders-service. |
| orders-service | Java 21, Spring Boot, Spring JDBC, Spring Data Redis | Управляет заказами: проверяет покупателя через customers-service, сохраняет заказы в PostgreSQL, кэширует список заказов в Redis и отправляет уведомления через notify-service. |
| notify-service | Java 21, Spring Boot | Принимает HTTP-запросы с уведомлениями о создании и удалении заказов и записывает их в лог. |
| PostgreSQL | postgres:16 | Постоянно хранит данные покупателей и заказов в таблицах `customers` и `orders`. |
| Redis | redis:7-alpine | Кэширует список заказов на 30 секунд, уменьшая количество обращений к PostgreSQL; кэш очищается при изменении заказов. |

## 7. Почему Redis

Список заказов читается чаще, чем изменяется: повторные запросы `GET /orders` при неизменных данных возвращают один и тот же результат, а создание, обновление и удаление заказов происходят реже. Поэтому orders-service сохраняет список заказов в Redis на 30 секунд.

При повторных запросах сервис получает данные из кэша, не обращаясь к PostgreSQL. Это уменьшает время ответа и снижает нагрузку на базу данных. После создания, обновления или удаления заказа кэш очищается, поэтому следующий запрос загружает актуальные данные из PostgreSQL и записывает их в Redis заново.

## 8. Безопасность

1. **Секреты не попадают в Git:** файл `.env` с реальными настройками исключён через `.gitignore`, а в репозитории хранится только `.env.example` с примерами значений.
2. **Доступ к секретам ограничен:** права `600` на `.env` позволяют читать и изменять файл только его владельцу.
3. **Пароли не зашиты в код и Compose:** пароль базы передаётся через переменную `DB_PASSWORD`, а поиск по файлам позволяет обнаружить случайно записанные секреты.
4. **Наружу открыт только Gateway:** только контейнер Gateway публикует порт `8080` на хосте, а остальные сервисы доступны исключительно внутри Docker-сети.
5. **Внутренняя сеть изолирована:** сеть `backend` имеет параметр `internal: true`, поэтому контейнеры в ней не имеют прямого доступа из внешней сети.
6. **Контейнеры работают не от root:** сервисы запускаются от ограниченного пользователя `app`, что уменьшает последствия возможной компрометации приложения.
7. **Версия сервера скрыта:** настройка `server_tokens off` убирает номер версии nginx из HTTP-заголовков и затрудняет поиск известных уязвимостей.
8. **Частота запросов ограничена:** nginx разрешает в среднем пять запросов в секунду с одного IP с короткой очередью `burst=10`, а превышение лимита получает ответ `429`.
9. **Неизвестные адреса закрыты:** любой маршрут, который не описан в конфигурации Gateway, получает JSON-ответ `404` вместо передачи запроса внутренним сервисам.
10. **Используются параметризованные SQL-запросы:** значения передаются через `?` отдельно от SQL, поэтому пользовательский ввод не склеивается с запросом и не изменяет его структуру.
11. **История Git проверяется на секреты:** поиск `DB_PASSWORD=` в истории позволяет убедиться, что там остались только пример из `.env.example` и ссылки на переменные, а не реальный пароль.
