package com.acme.order.application;

import com.acme.order.persistence.CustomerMapper;
import com.acme.order.persistence.OrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class CustomerService {
    private final CustomerMapper customerMapper;
    private final OrderMapper orderMapper;

    public CustomerService(CustomerMapper customerMapper, OrderMapper orderMapper) {
        this.customerMapper = customerMapper;
        this.orderMapper = orderMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getCustomerSummary(long customerId) {
        Map<String, Object> summary = new LinkedHashMap<>(
                customerMapper.findCustomer(customerId)
        );
        summary.put("orderStats", orderMapper.aggregateCustomerOrders(customerId));
        return summary;
    }
}
