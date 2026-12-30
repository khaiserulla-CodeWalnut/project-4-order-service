package com.khaiserulla.order_service.model;

public enum OrderStatus {
    PLACED,     // saved and OrderPlaced published
    INVOICED    // later: when InvoiceGenerated comes back (Asif's round)
}