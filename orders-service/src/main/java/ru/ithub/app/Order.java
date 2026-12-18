package ru.ithub.app;

public record Order(long id, long customerId, String medicine, String dosage, int quantity, boolean paid) {
}