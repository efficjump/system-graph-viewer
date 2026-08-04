package com.acme.order.persistence;

import org.apache.ibatis.annotations.Mapper;

import java.util.List;
import java.util.Map;

@Mapper
public interface OrderMapper {
    Map<String, Object> findOrderDetail(long orderId);

    List<Map<String, Object>> findRecentOrders(int limit);

    Map<String, Object> aggregateCustomerOrders(long customerId);

    void insertOrder(Map<String, Object> order);

    void insertOrderItems(Map<String, Object> order);
}
