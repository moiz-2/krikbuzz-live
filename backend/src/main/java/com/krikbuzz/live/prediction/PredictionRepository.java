package com.krikbuzz.live.prediction;

import com.krikbuzz.live.prediction.dto.LeaderboardProjection;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PredictionRepository extends JpaRepository<Prediction, Long> {

    String LEADERBOARD_JPQL = """
            SELECT p.userId AS userId,
                   u.name AS name,
                   COALESCE(SUM(p.pointsAwarded), 0) AS points,
                   COALESCE(SUM(CASE WHEN p.pointsAwarded = 10 THEN 1 ELSE 0 END), 0) AS correctPredictions
            FROM Prediction p
            JOIN User u ON u.id = p.userId
            WHERE p.matchId = :matchId
              AND p.scored = true
            GROUP BY p.userId, u.name
            ORDER BY COALESCE(SUM(p.pointsAwarded), 0) DESC,
                     COALESCE(SUM(CASE WHEN p.pointsAwarded = 10 THEN 1 ELSE 0 END), 0) DESC,
                     p.userId ASC
            """;

    boolean existsByMatchIdAndUserIdAndInningsAndOverNumber(
            String matchId,
            UUID userId,
            int innings,
            int overNumber
    );

    List<Prediction> findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(
            String matchId,
            int cycleNumber,
            int innings,
            int overNumber
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Prediction p
            SET p.pointsAwarded = :pointsAwarded,
                p.actualRuns = :actualRuns,
                p.actualBucket = :actualBucket,
                p.scored = true,
                p.scoredAt = :scoredAt
            WHERE p.matchId = :matchId
              AND p.cycleNumber = :cycleNumber
              AND p.innings = :innings
              AND p.overNumber = :overNumber
              AND p.bucket = :bucket
              AND p.scored = false
            """)
    int markScoredByBucket(
            @Param("matchId") String matchId,
            @Param("cycleNumber") int cycleNumber,
            @Param("innings") int innings,
            @Param("overNumber") int overNumber,
            @Param("bucket") String bucket,
            @Param("pointsAwarded") int pointsAwarded,
            @Param("actualRuns") int actualRuns,
            @Param("actualBucket") String actualBucket,
            @Param("scoredAt") Instant scoredAt
    );

    @Query(LEADERBOARD_JPQL)
    List<LeaderboardProjection> findLeaderboard(@Param("matchId") String matchId);

    @Query(LEADERBOARD_JPQL)
    List<LeaderboardProjection> findLeaderboard(@Param("matchId") String matchId, Pageable pageable);
}
