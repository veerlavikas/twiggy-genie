package com.twiggy.genie.model;

import jakarta.persistence.*;

@Entity
@Table(name = "restaurants")
public class RestaurantEntity {
    @Id public String id;
    @Column(nullable = false) public String name;
    @Column(nullable = false) public String city;
    @Column(nullable = false) public String cuisine;
    public double rating = 4.0;
    public boolean isOpen = true;
    public double distanceKm = 3.0;
    public int avgPrepTimeMin = 15;
    @Column(columnDefinition = "TEXT") public String description = "";
}
