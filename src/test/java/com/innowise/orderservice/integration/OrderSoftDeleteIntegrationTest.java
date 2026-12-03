package com.innowise.orderservice.integration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.innowise.orderservice.entity.Order;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The guarantee of {@code @SQLDelete} on a real database: a removal of an order through the
 * entity manager does not delete the row, it marks it. The services never do this (the
 * repository has no {@code delete}), so this is the proof that the mapping alone keeps the
 * promise "an order is never removed".
 */
class OrderSoftDeleteIntegrationTest extends AbstractIntegrationTest {

  @Autowired
  private PlatformTransactionManager transactionManager;

  @PersistenceContext
  private EntityManager entityManager;

  private TransactionTemplate transaction;

  @BeforeEach
  void createTheTransactionTemplate() {
    transaction = new TransactionTemplate(transactionManager);
  }

  @Test
  void removingAnOrderThroughTheEntityManagerMarksTheRowAndKeepsIt() {
    long orderId = insertOrder(7, "PENDING", "0.00");
    Instant updatedBefore = updatedAtOf(orderId);
    long versionBefore = versionOf(orderId);

    transaction.executeWithoutResult(status ->
      entityManager.remove(entityManager.find(Order.class, orderId)));

    assertAll(
      () -> assertEquals(1L, countRows("orders"), "the row must stay"),
      () -> assertEquals(Boolean.TRUE, jdbcTemplate.queryForObject(
        "SELECT deleted FROM orders WHERE id = ?", Boolean.class, orderId)),
      () -> assertEquals(versionBefore + 1, versionOf(orderId)),
      () -> assertTrue(updatedAtOf(orderId).isAfter(updatedBefore)),
      () -> assertNull(transaction.execute(status -> entityManager.find(Order.class, orderId)),
        "a deleted order is hidden from find"));
  }

  /**
   * The cascade of the lines is the cascade of any removal of the parent: the lines are removed,
   * the order row stays. This pins the limit that the Javadoc of the entity names.
   */
  @Test
  void theLinesAreRemovedByTheCascadeWhileTheOrderRowStays() {
    long keyboard = insertItem("Keyboard", "49.90");
    long orderId = insertOrder(7, "PENDING", "49.90");
    insertOrderItem(orderId, keyboard, 1, "49.90");

    transaction.executeWithoutResult(status ->
      entityManager.remove(entityManager.find(Order.class, orderId)));

    assertAll(
      () -> assertEquals(1L, countRows("orders")),
      () -> assertEquals(0L, countRows("order_items")));
  }

  private long versionOf(long orderId) {
    return jdbcTemplate.queryForObject(
      "SELECT version FROM orders WHERE id = ?", Long.class, orderId);
  }

  private Instant updatedAtOf(long orderId) {
    return jdbcTemplate.queryForObject(
      "SELECT updated_at FROM orders WHERE id = ?", Timestamp.class, orderId)
      .toInstant();
  }
}
