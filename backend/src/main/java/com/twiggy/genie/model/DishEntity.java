package com.twiggy.genie.model;

import jakarta.persistence.*;

@Entity
@Table(name = "dishes", indexes = @Index(columnList = "restaurantId"))
public class DishEntity {
    @Id public String id;
    @Column(nullable = false) public String restaurantId;
    @Column(nullable = false) public String name;
    public double price;
    @Column(nullable = false) public String diet;
    public String spiceLevel = "medium";
    @Column(columnDefinition = "TEXT") public String allergensJson = "[]";
    public int prepTimeMin = 15;
    @Column(columnDefinition = "TEXT") public String description = "";
}
