package com.marketguard.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marketguard.domain.marketdata.PriceSnapshotRepository;
import com.marketguard.domain.marketdata.SnapshotPrice;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class SnapshotWindowsTest {

    @Test
    void evictsOldestMinuteBucketsOnceCacheExceedsLimit() {
        PriceSnapshotRepository repository = mock(PriceSnapshotRepository.class);
        Instant base = Instant.parse("2026-07-15T00:00:00Z");
        when(repository.findPricesBetween(any(), any())).thenAnswer(invocation -> List.of(
                new SnapshotPrice("005930", new BigDecimal("70000"), invocation.getArgument(0))));

        SnapshotWindows windows = new SnapshotWindows(repository, Duration.ofMinutes(3));
        int totalMinutes = SnapshotWindows.MAX_CACHED_MINUTES + 1;
        for (int minute = 0; minute < totalMinutes; minute++) {
            windows.latestUpTo(base.plusSeconds(minute * 60L));
        }
        // Minute 0 was evicted by the (MAX_CACHED_MINUTES + 1)th distinct minute, so querying it hits the repository again.
        windows.latestUpTo(base);

        verify(repository, times(totalMinutes + 1)).findPricesBetween(any(), any());
    }
}
