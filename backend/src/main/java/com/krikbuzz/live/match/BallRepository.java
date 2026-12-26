package com.krikbuzz.live.match;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BallRepository extends JpaRepository<Ball, Long> {

    List<Ball> findByMatchIdAndSeqGreaterThanOrderBySeqAsc(String matchId, int since);

    List<Ball> findByMatchIdAndCycleNumberAndSeqGreaterThanOrderBySeqAsc(String matchId, int cycleNumber, int since);

    List<Ball> findByMatchIdAndCycleNumberOrderBySeqAsc(String matchId, int cycleNumber);

    List<Ball> findByMatchIdAndCycleNumberAndInningsOrderBySeqAsc(String matchId, int cycleNumber, int innings);

    List<Ball> findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderBySeqAsc(
            String matchId,
            int cycleNumber,
            int innings,
            int overNumber
    );

    boolean existsByMatchIdAndCycleNumberAndInningsAndOverNumberGreaterThanEqual(
            String matchId,
            int cycleNumber,
            int innings,
            int overNumber
    );

    @Query("SELECT COALESCE(MAX(b.seq), 0) FROM Ball b WHERE b.matchId = :matchId")
    int findMaxSeqByMatchId(@Param("matchId") String matchId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Ball b
            SET b.commentary = :commentary
            WHERE b.id = :ballId
              AND b.matchId = :matchId
              AND b.cycleNumber = :cycleNumber
              AND (b.commentary IS NULL OR TRIM(b.commentary) = '')
              AND EXISTS (
                  SELECT 1 FROM Match m
                  WHERE m.id = :matchId AND m.currentCycle = :cycleNumber
              )
            """)
    int updateCommentaryIfBlankInCurrentCycle(
            @Param("ballId") Long ballId,
            @Param("matchId") String matchId,
            @Param("cycleNumber") int cycleNumber,
            @Param("commentary") String commentary
    );
}
