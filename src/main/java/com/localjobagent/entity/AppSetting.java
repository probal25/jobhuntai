package com.localjobagent.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** One setting overridden on the dashboard (Flyway V5). See SettingsService for the names. */
@Entity
@Table(name = "app_settings")
public class AppSetting {

    @Id
    @Column(length = 64)
    private String name;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String value;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public AppSetting() {}

    public AppSetting(String name, String value) {
        this.name = name;
        this.value = value;
        this.updatedAt = LocalDateTime.now();
    }

    public String getName() { return name; }
    public String getValue() { return value; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
