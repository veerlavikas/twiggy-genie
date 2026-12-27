package com.twiggy.genie.model;

import jakarta.persistence.*;

@Entity
@Table(name = "confirmations")
public class ConfirmationEntity {
    @Id public String id;
    @Column(nullable = false) public Long userId;
    @Column(nullable = false) public String cartHash;
    public double total;
    @Column(columnDefinition = "LONGTEXT") public String itemsJson;
    public boolean requiresHighValueConfirm;
    public long expiresAtEpochSec;
    public boolean used = false;
}
