package com.twiggy.genie.model;

import jakarta.persistence.*;

@Entity
@Table(name = "users")
public class UserEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(unique = true, nullable = false) public String email;
    @Column(nullable = false) public String passwordHash;
    @Column(unique = true, nullable = false) public String token;
    public String name = "User";
    public String address = "123 Main Road";
    public String city = "Hyderabad";
    public String diet = "veg";
    @Column(columnDefinition = "TEXT") public String allergensJson = "[]";
    public int budget = 500;
}
