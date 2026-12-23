package demo.command;

import demo.api.TrustCommands;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;

@DubboService
public class TrustCommandService implements TrustCommands {
    private static final Logger log = LoggerFactory.getLogger(TrustCommandService.class);
    private final JdbcTemplate db;

    public TrustCommandService(JdbcTemplate db) { this.db = db; }

    @Override
    public List<Map<String,String>> list(long tenant, long enterprise, String applyNo, String traceId) {
        if (tenant <= 0 || enterprise <= 0 || !UUID.fromString(applyNo).toString().equals(applyNo)
                || !UUID.fromString(traceId).toString().equals(traceId))
            throw new IllegalArgumentException("Invalid command query");
        List<Map<String,String>> rows = db.query("""
                SELECT command_no, ticket_no, status FROM command_record
                WHERE tenant_id=? AND enterprise_id=? AND apply_no=? ORDER BY ticket_no
                """, (rs,i) -> {
                    Map<String,String> row = new HashMap<>();
                    row.put("commandNo",rs.getString(1));
                    row.put("ticket",rs.getString(2));
                    row.put("status",rs.getString(3));
                    return row;
                },tenant,enterprise,applyNo);
        log.info("traceId={} applyNo={} commands={}",traceId,applyNo,rows.size());
        return rows;
    }
}
