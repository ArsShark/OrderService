package com.innowise.orderservice.dto.response;

import com.innowise.orderservice.entity.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * An order as the order service itself knows it.
 *
 * <p>This is the answer of {@code OrderService} to the layer above, not the body of an HTTP
 * answer: the facade looks the owner up by {@code userId} and turns this record into the answer
 * with the user.
 */
public record OrderResponse(
  Long id,
  Long userId,
  OrderStatus status,
  BigDecimal totalPrice,
  List<OrderItemResponse> items,
  Instant createdAt,
  Instant updatedAt) {

  /** Keeps a log line short: no lines of the order. */
  @Override
  public String toString() {
    return String.format("OrderResponse[id=%d, userId=%d, status=%s, totalPrice=%s]",
      id, userId, status, totalPrice);
  }
}
