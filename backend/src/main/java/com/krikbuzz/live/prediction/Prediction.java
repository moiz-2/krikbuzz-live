package com.krikbuzz.live.prediction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "predictions",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_predictions_user_over",
                columnNames = {"match_id", "user_id", "innings", "over_number"}
        )
)
public class Prediction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "cycle_number", nullable = false)
    private int cycleNumber;

    @Column(name = "innings", nullable = false)
    private int innings;

    @Column(name = "over_number", nullable = false)
    private int overNumber;

    @Column(name = "bucket", nullable = false, length = 16)
    private String bucket;

    @Column(name = "points_awarded")
    private Integer pointsAwarded;

    @Column(name = "actual_runs")
    private Integer actualRuns;

    @Column(name = "actual_bucket", length = 16)
    private String actualBucket;

    @Column(name = "scored", nullable = false)
    private boolean scored;

    @Column(name = "scored_at")
    private Instant scoredAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Prediction() {
    }

    public Prediction(
            String matchId,
            UUID userId,
            int cycleNumber,
            int innings,
            int overNumber,
            String bucket,
            Instant createdAt
    ) {
        this.matchId = matchId;
        this.userId = userId;
        this.cycleNumber = cycleNumber;
        this.innings = innings;
        this.overNumber = overNumber;
        this.bucket = bucket;
        this.scored = false;
        this.createdAt = createdAt;
    }

    @PrePersist
    void onCreate() {
        if (this.cycleNumber <= 0) {
            this.cycleNumber = 1;
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public String getMatchId() {
        return matchId;
    }

    public UUID getUserId() {
        return userId;
    }

    public int getCycleNumber() {
        return cycleNumber;
    }

    public int getInnings() {
        return innings;
    }

    public int getOverNumber() {
        return overNumber;
    }

    public String getBucket() {
        return bucket;
    }

    public Integer getPointsAwarded() {
        return pointsAwarded;
    }

    public Integer getActualRuns() {
        return actualRuns;
    }

    public String getActualBucket() {
        return actualBucket;
    }

    public boolean isScored() {
        return scored;
    }

    public Instant getScoredAt() {
        return scoredAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
