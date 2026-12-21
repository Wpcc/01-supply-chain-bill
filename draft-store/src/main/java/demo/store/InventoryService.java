package demo.store;

import demo.api.Inventory;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@DubboService
public class InventoryService implements Inventory {
    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);
    private final InventoryMapper mapper;

    private final Reservations reservations;

    public InventoryService(InventoryMapper mapper, Reservations reservations) {
        this.reservations = reservations;
        this.mapper = mapper;
    }

    @Override
    public String reserve(long tenantId, long enterpriseId, String ticket, String ref,
                          String purpose, boolean release, String traceId) {
        return reservations.execute(new ReservationMapper.Command(
                tenantId, enterpriseId, ticket, ref, purpose, release, traceId));
    }

    @Override
    public String status(long tenantId, long enterpriseId, String ticket, String traceId) {
        String status = mapper.findStatus(tenantId, enterpriseId, ticket);
        if (status == null) status = "NOT_FOUND";
        log.info("traceId={} tenant={} enterprise={} inventory result={}",
                traceId, tenantId, enterpriseId, status);
        return status;
    }
}
