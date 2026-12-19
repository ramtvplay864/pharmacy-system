package ru.ithub.app;

public record OrderInput(long customerId, String medicine, String dosage, int quantity, boolean paid) {
}