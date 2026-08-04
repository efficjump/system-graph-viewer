package com.acme.order.persistence;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

import java.util.Map;

@Mapper
public interface InventoryMapper {
    @Update("""
            update inventory
               set available_quantity = available_quantity - #{quantity}
             where product_id = #{productId}
               and available_quantity >= #{quantity}
            """)
    int reserveStock(Map<String, Object> request);
}
