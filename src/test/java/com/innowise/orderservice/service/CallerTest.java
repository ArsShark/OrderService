package com.innowise.orderservice.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.innowise.orderservice.TestEntities;
import com.innowise.orderservice.entity.Order;
import org.junit.jupiter.api.Test;

class CallerTest {

  private static final Order ORDER = TestEntities.order(5L, 7L);

  @Test
  void anOwnerAndAnAdminMayAccessTheOrderButAnotherUserMayNot() {
    assertAll(
      () -> assertTrue(new Caller(7L, false).canAccess(ORDER)),
      () -> assertTrue(new Caller(1L, true).canAccess(ORDER)),
      () -> assertTrue(new Caller(null, true).canAccess(ORDER)),
      () -> assertFalse(new Caller(8L, false).canAccess(ORDER)));
  }

  @Test
  void aCallerWithoutAProfileOwnsNothing() {
    assertFalse(new Caller(null, false).canAccess(ORDER));
  }
}
