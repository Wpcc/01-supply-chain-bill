package demo.store;

import demo.store.ReservationMapper.Command;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.concurrent.TimeUnit;
import org.redisson.api.RedissonClient;
import org.slf4j.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class Reservations {
    private static final Logger log = LoggerFactory.getLogger(Reservations.class);
    private final ReservationMapper db;
    private final TransactionTemplate tx;
    private final Optional<RedissonClient> redis;

    Reservations(ReservationMapper db, TransactionTemplate tx, Optional<RedissonClient> redis) {
        this.db = db;
        this.tx = tx;
        this.redis = redis;
    }

    String execute(Command c) {
        return execute(c,null);
    }

    String discount(Command c, BooleanSupplier eligible) {
        return execute(c,eligible);
    }

    private String execute(Command c, BooleanSupplier eligible) {
        if (c.tenant() <= 0 || c.enterprise() <= 0 || c.ticket() == null || !c.ticket().matches("DEMO[0-9]{3}")
                || c.ref() == null || !c.ref().matches(eligible==null ? "[A-Z0-9_-]{1,64}" : "DT:[a-f0-9-]{36}")
                || !("TRUST".equals(c.purpose()) || "DISCOUNT".equals(c.purpose()))) {
            return "INVALID_REQUEST";
        }
        try {
            String result = guarded(c, eligible);
            log.info("traceId={} tenant={} enterprise={} ref={} purpose={} release={} result={}",
                    c.trace(), c.tenant(), c.enterprise(), c.ref(), c.purpose(), c.release(), result);
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "BUSY";
        } catch (RuntimeException e) {
            log.error("traceId={} ref={} reservation failed", c.trace(), c.ref(), e);
            return "STORE_UNAVAILABLE";
        }
    }

    private String guarded(Command c, BooleanSupplier eligible) throws InterruptedException {
        if (redis.isEmpty()) return commit(c, eligible);
        var lock = redis.get().getLock(c.key());
        if (!lock.tryLock(600, TimeUnit.MILLISECONDS)) return "BUSY";
        try {
            return commit(c, eligible);
        } finally {
            // The transaction has already committed or rolled back here.
            lock.unlock();
        }
    }

    private String commit(Command c, BooleanSupplier eligible) {
        try {
            String result = tx.execute(status -> mutate(c, eligible));
            if (!"OCCUPIED".equals(result)) return result;
        } catch (DuplicateKeyException duplicate) {
            // Two different tickets may race using the same request id.
            // The losing update has rolled back. Re-read outside the old snapshot.
            String previous = db.previous(c);
            if (previous == null || c.release()) throw duplicate;
            return previous;
        }
        String previous = db.previous(c);
        if (previous == null) return "OCCUPIED";
        return c.release() && "LOCKED".equals(previous) ? "BUSY" : previous;
    }

    private String mutate(Command c, BooleanSupplier eligible) {
        String prior = db.previous(c);
        if (prior != null && (!c.release() || !"LOCKED".equals(prior))) return prior;
        if (c.release() && prior == null) return "NOT_FOUND";
        // Check after replay detection, under the same transaction and inventory lock.
        if (!c.release() && eligible!=null && !eligible.getAsBoolean()) return "INELIGIBLE";
        Integer version = db.version(c);
        if (version == null) return "NOT_FOUND";
        String from = c.release() ? "LOCKED" : "AVAILABLE";
        String to = c.release() ? "AVAILABLE" : "LOCKED";
        if (db.change(c, version, from, to) != 1) return "OCCUPIED";
        if (c.release()) {
            if (db.release(c) != 1) throw new IllegalStateException("Reservation owner changed");
        } else {
            db.reserve(c);
        }
        String event = c.release() ? "RELEASED" : "LOCKED";
        db.append(c, event, version + 1);
        return event;
    }
}