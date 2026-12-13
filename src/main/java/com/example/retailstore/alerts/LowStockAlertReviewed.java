package com.example.retailstore.alerts;

import com.example.retailstore.shared.events.DomainEvent;

/** Indicates that an administrator changed an alert's acknowledgement state. */
public record LowStockAlertReviewed(Long alertId, boolean acknowledged) implements DomainEvent {}
