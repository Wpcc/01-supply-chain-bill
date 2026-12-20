package demo.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface InventoryMapper {
    String findStatus(@Param("tenantId") long tenantId,
                      @Param("enterpriseId") long enterpriseId,
                      @Param("ticket") String ticket);
}