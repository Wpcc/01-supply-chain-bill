package demo.store;

import org.apache.ibatis.annotations.*;

@Mapper
public interface ReservationMapper {
    record Command(long tenant, long enterprise, String ticket, String ref,
                   String purpose, boolean release, String trace) {
        String key() {
            return "draft:inventory:" + tenant + ":" + enterprise + ":" + ticket;
        }
    }

    @Select("""
        SELECT CASE WHEN ticket_no <> #{ticket} OR purpose <> #{purpose}
                    THEN 'KEY_CONFLICT' ELSE state END
        FROM inventory_lock
        WHERE tenant_id=#{tenant} AND enterprise_id=#{enterprise} AND request_id=#{ref}
        """)
    String previous(Command cmd);

    @Select("""
        SELECT version FROM bill_inventory
        WHERE tenant_id=#{tenant} AND enterprise_id=#{enterprise} AND ticket_no=#{ticket}
        """)
    Integer version(Command cmd);

    @Update("""
        UPDATE bill_inventory SET status=#{next}, version=version+1
        WHERE tenant_id=#{c.tenant} AND enterprise_id=#{c.enterprise} AND ticket_no=#{c.ticket}
          AND version=#{version} AND status=#{expected}
        """)
    int change(@Param("c") Command c, @Param("version") int version,
               @Param("expected") String expected, @Param("next") String next);

    @Insert("""
        INSERT INTO inventory_lock (tenant_id,enterprise_id,request_id,ticket_no,purpose,state)
        VALUES (#{tenant},#{enterprise},#{ref},#{ticket},#{purpose},'LOCKED')
        """)
    void reserve(Command cmd);

    @Update("""
        UPDATE inventory_lock SET state='RELEASED', released_at=CURRENT_TIMESTAMP(3)
        WHERE tenant_id=#{tenant} AND enterprise_id=#{enterprise}
          AND request_id=#{ref} AND ticket_no=#{ticket} AND purpose=#{purpose} AND state='LOCKED'
        """)
    int release(Command cmd);

    @Insert("""
        INSERT INTO inventory_flow
        (tenant_id,enterprise_id,ticket_no,request_id,event_type,inventory_version,trace_id)
        VALUES (#{c.tenant},#{c.enterprise},#{c.ticket},#{c.ref},#{event},#{version},#{c.trace})
        """)
    void append(@Param("c") Command c, @Param("event") String event, @Param("version") int version);
}