package com.innowise.orderservice.service;

import com.innowise.orderservice.dto.response.UserInfo;
import com.innowise.orderservice.exception.UserServiceUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Finds the owners of orders: from the cache or from the User Service through the circuit
 * breaker, see {@link UserProfileCache}. It never throws
 * because of the User Service: an order is worth showing without its owner, so a failure becomes
 * {@link UserLookup#unavailable()}.
 *
 * <p>For a list of ids every distinct id is asked once. The first failure of a call stops the
 * rest of that call: a User Service that hangs would otherwise cost one timeout per owner, and a
 * page of 100 orders could wait for minutes. This class has no transaction on purpose: it makes
 * HTTP calls, and a transaction around them would hold a database connection.
 */
@Component
public class UserInfoResolver {

  private static final Logger LOGGER = LoggerFactory.getLogger(UserInfoResolver.class);

  private final UserProfileCache profiles;

  public UserInfoResolver(UserProfileCache profiles) {
    this.profiles = profiles;
  }

  /** Looks one owner up. */
  public UserLookup lookup(Long userId) {
    return lookup(List.of(userId)).get(userId);
  }

  /**
   * Looks up every distinct owner once.
   *
   * @param userIds the ids of the owners; duplicates are asked once
   * @return the result for every distinct id, in the order of first appearance
   */
  public Map<Long, UserLookup> lookup(Collection<Long> userIds) {
    Map<Long, UserLookup> results = new LinkedHashMap<>();
    boolean failed = false;
    for (Long userId : new LinkedHashSet<>(userIds)) {
      if (failed) {
        results.put(userId, UserLookup.unavailable());
        continue;
      }
      try {
        UserInfo user = profiles.find(userId);
        results.put(userId, user == null ? UserLookup.notFound() : UserLookup.found(user));
      } catch (CallNotPermittedException e) {
        LOGGER.warn("The circuit breaker of the user service is open: no user data in the answer");
        failed = true;
        results.put(userId, UserLookup.unavailable());
      } catch (UserServiceUnavailableException e) {
        // The client has logged the reason.
        failed = true;
        results.put(userId, UserLookup.unavailable());
      }
    }
    return results;
  }
}
