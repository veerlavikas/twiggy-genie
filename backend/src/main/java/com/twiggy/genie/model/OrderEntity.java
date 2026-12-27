package com.twiggy.genie.model;

import jakarta.persistence.*;

@Entity
@Table(name = "orders")
public class OrderEntity {
    @Id public String id;
    @Column(nullable = false) public Long userId;
    public String restaurantName;
    @Column(columnDefinition = "LONGTEXT") public String itemsJson;
    public double total;
    public String status;
    public int etaMin;
    public long createdAtEpochSec;
}
