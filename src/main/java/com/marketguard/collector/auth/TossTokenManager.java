package com.marketguard.collector.auth;

import com.marketguard.collector.client.TossApiException;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * OAuth2 Client Credentials 액세스 토큰을 캐싱·갱신한다.
 * - 만료 직전(SAFETY_MARGIN)에 선제적으로 재발급
 * - double-checked locking으로 다중 스레드 동시 갱신을 1회로 제한(single-flight)
 * - 발급이 실패하면 30초부터 두 배씩(최대 10분, Retry-After가 더 길면 그만큼) 기다리는 동안 모든 호출을
 *   토스에 보내지 않고 바로 실패시킨다. 등록되지 않은 IP(403)처럼 재시도해도 소용없는 실패에
 *   여러 스케줄러가 쉬지 않고 발급을 요청해 차단을 키우지 않도록 하기 위해서다.
 * 실제 발급 HTTP 호출은 TossTokenClient(감사·회복탄력성 적용)에 위임한다.
 */
@Slf4j
@Component
public class TossTokenManager {

    private static final Duration SAFETY_MARGIN = Duration.ofSeconds(30);
    static final Duration FIRST_BACKOFF = Duration.ofSeconds(30);
    static final Duration MAX_BACKOFF = Duration.ofMinutes(10);
    /** Toss가 요청한 대기의 상한. 터무니없이 큰 Retry-After가 시각 계산을 넘치게 하거나 수집을 며칠씩 멈추지 않도록. */
    static final Duration MAX_REQUESTED_WAIT = Duration.ofHours(24);
    /** 지속적인 401 응답으로 토큰 재발급 루프가 돌지 않도록 무효화 간 최소 간격을 둔다. */
    static final Duration INVALIDATE_COOLDOWN = Duration.ofSeconds(10);

    private final TossTokenClient tokenClient;
    private final Clock clock;

    private record CachedToken(String value, Instant expiresAt) {
        boolean isValidAt(Instant now) {
            return now.isBefore(expiresAt);
        }
    }

    private volatile CachedToken cached;
    /** 다음 발급 시도가 허용되는 시각. 아래 네 필드는 this 잠금 안에서만 바꾼다. */
    private Instant nextAttemptAt = Instant.EPOCH;
    private int consecutiveFailures;
    private Instant lastInvalidatedAt = Instant.EPOCH;
    private String lastInvalidatedToken;

    public TossTokenManager(TossTokenClient tokenClient, Clock clock) {
        this.tokenClient = tokenClient;
        this.clock = clock;
    }

    public String getAccessToken() {
        CachedToken current = cached;
        if (current != null && current.isValidAt(clock.instant())) {
            return current.value();
        }
        synchronized (this) {
            current = cached;
            if (current != null && current.isValidAt(clock.instant())) { // 다른 스레드가 이미 갱신했는지 재확인
                return current.value();
            }
            if (clock.instant().isBefore(nextAttemptAt)) {
                throw new TossTokenUnavailableException(nextAttemptAt);
            }
            try {
                current = refresh();
            } catch (RuntimeException exception) {
                consecutiveFailures++;
                Duration wait = backoff(consecutiveFailures, exception);
                // 발급 호출 안의 재시도 대기가 길 수 있으므로, 대기 시간은 실패가 돌아온 시각부터 센다.
                nextAttemptAt = clock.instant().plus(wait);
                log.warn("토스 토큰 발급 실패({}회 연속, {}). {}초 동안 다시 요청하지 않습니다.",
                        consecutiveFailures, describe(exception), wait.toSeconds());
                throw exception;
            }
            consecutiveFailures = 0;
            nextAttemptAt = Instant.EPOCH;
            return current.value();
        }
    }

    /**
     * 시장데이터 호출이 401을 돌려줬을 때, 실패한 토큰이 현재 캐시된 토큰과 같으면 즉시 비워 다음 요청에서 재발급하게 한다.
     * 이미 다른 스레드가 새 토큰으로 교체했거나 직전에 무효화한 경우에는 무시한다.
     */
    public void invalidateIfMatches(String failedToken) {
        if (failedToken == null || failedToken.isBlank()) {
            return;
        }
        synchronized (this) {
            CachedToken current = cached;
            if (current == null || !failedToken.equals(current.value())) {
                return;
            }
            Instant now = clock.instant();
            // 쿨다운은 같은 토큰 값이 다시 발급된 경우에만 적용한다. 새로 발급된 다른 토큰은 즉시 무효화한다.
            if (failedToken.equals(lastInvalidatedToken)
                    && now.isBefore(lastInvalidatedAt.plus(INVALIDATE_COOLDOWN))) {
                return;
            }
            lastInvalidatedToken = failedToken;
            lastInvalidatedAt = now;
            cached = null;
            log.warn("토스 액세스 토큰이 401 응답으로 무효화되었습니다. 다음 요청에서 재발급합니다.");
        }
    }

    /** 30초에서 시작해 실패할 때마다 두 배, 최대 10분. 토스가 Retry-After로 더 길게 요구하면 그 값(최대 24시간)을 따른다. */
    static Duration backoff(int consecutiveFailures, RuntimeException failure) {
        Duration exponential = FIRST_BACKOFF.multipliedBy(1L << Math.min(consecutiveFailures - 1, 20));
        Duration wait = exponential.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : exponential;
        if (failure instanceof TossApiException api && api.requestedRetryAfter() != null
                && api.requestedRetryAfter().compareTo(wait) > 0) {
            Duration requested = api.requestedRetryAfter();
            return requested.compareTo(MAX_REQUESTED_WAIT) > 0 ? MAX_REQUESTED_WAIT : requested;
        }
        return wait;
    }

    /** 원인을 알 수 있게 HTTP 상태만 남긴다(응답 본문과 자격 증명은 남기지 않는다). */
    private static String describe(RuntimeException failure) {
        return failure instanceof TossApiException api
                ? "HTTP " + api.status().value()
                : failure.getClass().getSimpleName();
    }

    private CachedToken refresh() {
        TokenResponse response = tokenClient.issue();
        if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
            throw new IllegalStateException("토스 토큰 응답이 비어 있습니다.");
        }
        if (response.tokenType() == null || !"Bearer".equalsIgnoreCase(response.tokenType())) {
            throw new IllegalStateException("토스 토큰 타입이 Bearer가 아닙니다.");
        }
        if (response.expiresIn() <= SAFETY_MARGIN.toSeconds()) {
            throw new IllegalStateException("토스 토큰 유효기간이 안전 여유시간보다 짧습니다.");
        }
        Instant now = clock.instant();
        Instant refreshedExpiresAt;
        try {
            refreshedExpiresAt = now.plusSeconds(response.expiresIn()).minus(SAFETY_MARGIN);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("토스 토큰 유효기간이 올바르지 않습니다.", exception);
        }
        CachedToken refreshed = new CachedToken(response.accessToken(), refreshedExpiresAt);
        this.cached = refreshed;
        log.info("토스 액세스 토큰 갱신 완료 (만료 예정: {})", refreshedExpiresAt);
        return refreshed;
    }
}
