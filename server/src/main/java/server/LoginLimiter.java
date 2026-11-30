package server;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wrong passwords per account and per address: after 5 misses in a row, each further one locks sign-in longer (30 s,
 * 1 min, 2 min… up to 15 min). A right password resets the account's count, and so do 15 quiet minutes, so a shared
 * key (a kiosk) isn't locked by typos that add up over weeks.
 * shortcut: kept in this server's memory, so it resets on restart and isn't shared between servers; move it to the
 * database when there's more than one server instance.
 */
final class LoginLimiter {

	private record Misses( int count, Instant lockedUntil, Instant last ) { }

	private final Map<String, Misses> misses = new ConcurrentHashMap<>();

	/** Seconds until these keys may try again; 0 when they may now. */
	long waitSeconds ( String... keys ) {

		long wait = 0;
		for ( String key : keys ) {
			Misses m = misses.get(key);
			if ( m != null ) wait = Math.max(wait, java.time.Duration.between(Instant.now(), m.lockedUntil()).toSeconds());
		}
		return Math.max(0, wait);

	}

	void failed ( String... keys ) { failed(Instant.now(), keys); }

	void failed ( Instant now, String... keys ) {

		for ( String key : keys )
			misses.merge(key, new Misses(1, Instant.EPOCH, now), ( old, first ) -> {
				if ( old.last().isBefore(now.minusSeconds(900)) ) return first;
				int count = old.count() + 1;
				Instant lock = count >= 5 ? now.plusSeconds(Math.min(900, 30L << Math.min(5, count - 5))) : old.lockedUntil();
				return new Misses(count, lock, now);
			});
		if ( misses.size() > 10_000 ) misses.values().removeIf(m -> m.last().isBefore(now.minusSeconds(3600))); // keep memory bounded

	}

	void succeeded ( String key ) { misses.remove(key); }

}
