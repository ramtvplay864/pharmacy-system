# Аптека

Аптека принимает заказы на лекарства от покупателей и сообщает, когда заказ создан.

**Автор:** Агаев Рамазан Тагирович  
**Группа:** 3П1.24

## Состав системы

- **gateway** — nginx, единственный вход на порту `8080`;
- **customers-service** — управление покупателями, CRUD;
- **orders-service** — управление заказами, CRUD, кэш Redis, вызовы других сервисов;
- **notify-service** — запись уведомлений в лог;
- **PostgreSQL 16** — хранение данных, volume `db_data`;
- **Redis 7** — кэширование списка заказов.

## Запуск

1. Создайте файл с настройками и заполните его значения:

   ```bash
   cp .env.example .env
   ```

2. Соберите образы и запустите систему:

   ```bash
   docker compose up -d --build
   ```

3. Проверьте состояние контейнеров:

   ```bash
   docker compose ps
   ```

## Проверка

```bash
curl http://localhost:8080/api/customers
curl http://localhost:8080/api/orders
curl http://localhost:8080/api/notifications
./scripts/check.sh
```

## Документация

- [Архитектура и схемы C4](docs/architecture.md)
- Картинки: `docs/*.png`
- [Описание конфликта слияния](git-conflict.md)

## Образы Docker

- `ramtvplay864/pharmacy-customers:1.0`
- `ramtvplay864/pharmacy-orders:1.0`
- `ramtvplay864/pharmacy-notify:1.0`
