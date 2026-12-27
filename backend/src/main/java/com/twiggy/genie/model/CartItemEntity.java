package com.twiggy.genie.model;

import jakarta.persistence.*;

@Entity
@Table(name = "cart_items", uniqueConstraints = @UniqueConstraint(columnNames = {"userId", "dishId"}))
public class CartItemEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(nullable = false) public Long userId;
    @Column(nullable = false) public String dishId;
    public int qty = 1;
}
