package ru.ithub.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@RestController
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);
    private static final String CACHE_KEY = "orders:all";

    private static final RowMapper<Order> ROW = (rs, n) -> new Order(
            rs.getLong("id"), rs.getLong("customer_id"),
            rs.getString("medicine"), rs.getString("dosage"), rs.getInt("quantity"),
            rs.getBoolean("paid"));

    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final RestClient people;
    private final RestClient notify;

    public OrderController(JdbcTemplate db, StringRedisTemplate redis, ObjectMapper json,
                           @Value("${app.people-url}") String peopleUrl,
                           @Value("${app.notify-url}") String notifyUrl) {
        this.db = db;
        this.redis = redis;
        this.json = json;
        this.people = RestClient.create(peopleUrl);
        this.notify = RestClient.create(notifyUrl);
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok", "service", "orders-service");
    }

    @GetMapping("/orders")
    public ResponseEntity<List<Order>> all() throws Exception {
        String cached = redis.opsForValue().get(CACHE_KEY);
        if (cached != null) {
            List<Order> list = json.readValue(cached, new TypeReference<List<Order>>() { });
            return ResponseEntity.ok().header("X-Cache", "HIT").body(list);
        }
        List<Order> list = db.query("SELECT * FROM orders ORDER BY id", ROW);
        redis.opsForValue().set(CACHE_KEY, json.writeValueAsString(list),
                Duration.ofSeconds(30));
        return ResponseEntity.ok().header("X-Cache", "MISS").body(list);
    }

    @GetMapping("/orders/{id}")
    public ResponseEntity<Order> one(@PathVariable("id") long id) {
        List<Order> found = db.query("SELECT * FROM orders WHERE id = ?", ROW, id);
        if (found.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(found.get(0));
    }

    @PostMapping("/orders")
    public ResponseEntity<?> create(@RequestBody OrderInput in) {
        if (in.medicine() == null || in.medicine().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "medicine обязателен"));
        }
        try {
            people.get().uri("/customers/{id}", in.customerId()).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            return ResponseEntity.badRequest().body(Map.of("error", "покупатель не найден: "
                    + in.customerId()));
        } catch (RestClientException e) {
            log.error("Сервис customers-service недоступен: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "customers-service недоступен"));
        }
        Long id = db.queryForObject(
                "INSERT INTO orders (customer_id, medicine, dosage, quantity, paid) VALUES (?, ?, ?, ?, ?) RETURNING id",
                Long.class, in.customerId(), in.medicine(), in.dosage(), in.quantity(),
                in.paid());
        redis.delete(CACHE_KEY);
        sendNotification("Новая запись – заказ #" + id + ": " + in.medicine() + " (покупатель id=" + in.customerId() + ")");
        log.info("Сохранено: заказ, id={}", id);
        return ResponseEntity.status(HttpStatus.CREATED).body(new Order(id, in.customerId(),
                in.medicine(), in.dosage(), in.quantity(), in.paid()));
    }

    @PutMapping("/orders/{id}")
    public ResponseEntity<?> update(@PathVariable("id") long id, @RequestBody OrderInput in) {
        int rows = db.update("UPDATE orders SET customer_id = ?, medicine = ?, dosage = ?, quantity = ?, paid = ? WHERE id = ?",
                in.customerId(), in.medicine(), in.dosage(), in.quantity(), in.paid(), id);
        if (rows == 0) {
            return ResponseEntity.notFound().build();
        }
        redis.delete(CACHE_KEY);
        return ResponseEntity.ok(new Order(id, in.customerId(), in.medicine(), in.dosage(),
                in.quantity(), in.paid()));
    }

    @DeleteMapping("/orders/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") long id) {
        int rows = db.update("DELETE FROM orders WHERE id = ?", id);
        if (rows == 0) {
            return ResponseEntity.notFound().build();
        }
        redis.delete(CACHE_KEY);
        sendNotification("Удалено: заказ #" + id);
        return ResponseEntity.noContent().build();
    }

    private void sendNotification(String text) {
        try {
            notify.post().uri("/notify")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("message", text))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("Уведомление не отправлено: {}", e.getMessage());
        }
    }
}