package com.twiggy.genie.model;

import jakarta.persistence.*;

@Entity
@Table(name = "chat_messages")
public class ChatMessageEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(nullable = false) public Long userId;
    @Column(nullable = false) public String role;
    @Column(columnDefinition = "LONGTEXT") public String content;
    @Column(columnDefinition = "LONGTEXT") public String toolsJson = "[]";
    public long createdAtEpochSec = System.currentTimeMillis() / 1000;
}
