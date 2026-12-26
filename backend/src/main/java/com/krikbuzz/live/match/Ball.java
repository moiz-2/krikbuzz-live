package com.krikbuzz.live.match;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "balls")
public class Ball {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(name = "seq", nullable = false)
    private int seq;

    @Column(name = "cycle_number", nullable = false)
    private int cycleNumber;

    @Column(name = "innings", nullable = false)
    private int innings;

    @Column(name = "over_number", nullable = false)
    private int overNumber;

    @Column(name = "ball_in_over", nullable = false)
    private int ballInOver;

    @Column(name = "batter", nullable = false, length = 255)
    private String batter;

    @Column(name = "bowler", nullable = false, length = 255)
    private String bowler;

    @Column(name = "runs_batter", nullable = false)
    private int runsBatter;

    @Column(name = "extras", nullable = false)
    private int extras;

    @Column(name = "extra_type", length = 32)
    private String extraType;

    @Column(name = "is_legal", nullable = false)
    private boolean isLegal;

    @Column(name = "is_wicket", nullable = false)
    private boolean isWicket;

    @Column(name = "wicket_type", length = 64)
    private String wicketType;

    @Column(name = "commentary", columnDefinition = "TEXT")
    private String commentary;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Ball() {
    }

    public Ball(
            String matchId,
            int seq,
            int cycleNumber,
            int innings,
            int overNumber,
            int ballInOver,
            String batter,
            String bowler,
            int runsBatter,
            int extras,
            String extraType,
            boolean isLegal,
            boolean isWicket,
            String wicketType,
            String commentary,
            Instant createdAt
    ) {
        this.matchId = matchId;
        this.seq = seq;
        this.cycleNumber = cycleNumber;
        this.innings = innings;
        this.overNumber = overNumber;
        this.ballInOver = ballInOver;
        this.batter = batter;
        this.bowler = bowler;
        this.runsBatter = runsBatter;
        this.extras = extras;
        this.extraType = extraType;
        this.isLegal = isLegal;
        this.isWicket = isWicket;
        this.wicketType = wicketType;
        this.commentary = commentary;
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

    public int getSeq() {
        return seq;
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

    public int getBallInOver() {
        return ballInOver;
    }

    public String getBatter() {
        return batter;
    }

    public String getBowler() {
        return bowler;
    }

    public int getRunsBatter() {
        return runsBatter;
    }

    public int getExtras() {
        return extras;
    }

    public String getExtraType() {
        return extraType;
    }

    public boolean isLegal() {
        return isLegal;
    }

    public boolean isWicket() {
        return isWicket;
    }

    public String getWicketType() {
        return wicketType;
    }

    public String getCommentary() {
        return commentary;
    }

    public void setCommentary(String commentary) {
        this.commentary = commentary;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public int getTotalRuns() {
        return runsBatter + extras;
    }
}
