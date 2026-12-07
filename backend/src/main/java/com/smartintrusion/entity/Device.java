package com.smartintrusion.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(
    name = "devices",
    indexes = {
        @Index(name = "idx_devices_device_id", columnList = "device_id", unique = true)
    }
)
public class Device {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "device_id", nullable = false, unique = true, length = 64)
    private String deviceId;

    @Column(name = "device_status", nullable = false, length = 32)
    private String deviceStatus;

    @Column(name = "last_heartbeat")
    private Instant lastHeartbeat;

    @Column(name = "vibration_active")
    private Boolean vibrationActive = Boolean.FALSE;

    @Column(name = "ultrasonic_active")
    private Boolean ultrasonicActive = Boolean.FALSE;

    @Column(name = "distance_cm")
    private Integer distanceCm;

    @Column(name = "sensor_updated_at")
    private Instant sensorUpdatedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.deviceStatus == null) {
            this.deviceStatus = "OFFLINE";
        }
    }

    public Long getId() {
        return id;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    public String getDeviceStatus() {
        return deviceStatus;
    }

    public void setDeviceStatus(String deviceStatus) {
        this.deviceStatus = deviceStatus;
    }

    public Instant getLastHeartbeat() {
        return lastHeartbeat;
    }

    public void setLastHeartbeat(Instant lastHeartbeat) {
        this.lastHeartbeat = lastHeartbeat;
    }

    public Boolean getVibrationActive() {
        return vibrationActive;
    }

    public void setVibrationActive(Boolean vibrationActive) {
        this.vibrationActive = vibrationActive;
    }

    public Boolean getUltrasonicActive() {
        return ultrasonicActive;
    }

    public void setUltrasonicActive(Boolean ultrasonicActive) {
        this.ultrasonicActive = ultrasonicActive;
    }

    public Integer getDistanceCm() {
        return distanceCm;
    }

    public void setDistanceCm(Integer distanceCm) {
        this.distanceCm = distanceCm;
    }

    public Instant getSensorUpdatedAt() {
        return sensorUpdatedAt;
    }

    public void setSensorUpdatedAt(Instant sensorUpdatedAt) {
        this.sensorUpdatedAt = sensorUpdatedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
