package com.krikbuzz.live.match;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "matches")
public class Match {

    @Id
    @Column(name = "id", nullable = false, updatable = false, length = 64)
    private String id;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "team_a", nullable = false, length = 128)
    private String teamA;

    @Column(name = "team_b", nullable = false, length = 128)
    private String teamB;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "current_innings", nullable = false)
    private int currentInnings;

    @Column(name = "current_over", nullable = false, length = 16)
    private String currentOver;

    @Column(name = "current_cycle", nullable = false)
    private int currentCycle;

    @Column(name = "overs_per_innings", nullable = false)
    private int oversPerInnings;

    @Column(name = "next_seq", nullable = false)
    private int nextSeq;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Match() {
    }

    public Match(
            String id,
            String title,
            String teamA,
            String teamB,
            String status,
            int currentInnings,
            String currentOver,
            int currentCycle,
            int oversPerInnings,
            int nextSeq,
            Instant createdAt
    ) {
        this.id = id;
        this.title = title;
        this.teamA = teamA;
        this.teamB = teamB;
        this.status = status;
        this.currentInnings = currentInnings;
        this.currentOver = currentOver;
        this.currentCycle = currentCycle;
        this.oversPerInnings = oversPerInnings;
        this.nextSeq = nextSeq;
        this.createdAt = createdAt;
    }

    @PrePersist
    void onCreate() {
        if (this.status == null || this.status.isBlank()) {
            this.status = "LIVE";
        }
        if (this.currentInnings <= 0) {
            this.currentInnings = 1;
        }
        if (this.currentOver == null || this.currentOver.isBlank()) {
            this.currentOver = "0.0";
        }
        if (this.currentCycle <= 0) {
            this.currentCycle = 1;
        }
        if (this.oversPerInnings <= 0) {
            this.oversPerInnings = 5;
        }
        if (this.nextSeq <= 0) {
            this.nextSeq = 1;
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getTeamA() {
        return teamA;
    }

    public String getTeamB() {
        return teamB;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public int getCurrentInnings() {
        return currentInnings;
    }

    public void setCurrentInnings(int currentInnings) {
        this.currentInnings = currentInnings;
    }

    public String getCurrentOver() {
        return currentOver;
    }

    public void setCurrentOver(String currentOver) {
        this.currentOver = currentOver;
    }

    public int getCurrentCycle() {
        return currentCycle;
    }

    public void setCurrentCycle(int currentCycle) {
        this.currentCycle = currentCycle;
    }

    public int getOversPerInnings() {
        return oversPerInnings;
    }

    public void setOversPerInnings(int oversPerInnings) {
        this.oversPerInnings = oversPerInnings;
    }

    public int getNextSeq() {
        return nextSeq;
    }

    public void setNextSeq(int nextSeq) {
        this.nextSeq = nextSeq;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
