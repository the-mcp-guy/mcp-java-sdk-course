package com.themcpguy.tools;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Both methods return CompletableFuture so that non-reactive backends (JDBC, JPA,
 * a REST client) compose cleanly via Mono.fromFuture.
 * <p>
 * In a real application this would be a JPA repository or an HTTP client. Here it is
 * an interface with a small in-memory implementation, so the seam you would replace
 * is obvious and a test can substitute a repository that fails on purpose.
 */
public interface CustomerRepository {

    record Customer(String id, String name, String email, String accountStatus) {
    }

    /** A person at a customer. Customers are companies; contacts are the people there. */
    record Contact(String id, String customerId, String name, String email) {
    }

    /** Matches a customer by its own details, or by any of its contacts. An exact id match comes first. */
    CompletableFuture<List<Customer>> searchAsync(String query, int limit);

    /** Fails with NoSuchElementException if customerId does not exist. */
    CompletableFuture<Contact> addContactAsync(String customerId, String name, String email);

    /** Every customer, for the directory resource in Class 4. */
    CompletableFuture<List<Customer>> allAsync();

    /** The people at one customer, for the profile resource in Class 4. */
    CompletableFuture<List<Contact>> contactsForAsync(String customerId);

    /** Ways the fake backend can misbehave on searchAsync, so Class 6 can watch handlers react. */
    enum Failure {
        /** Behaves normally. What Classes 3 to 5 use. */
        NONE,
        /** Never answers in time: sleeps well past any sensible timeout. */
        SLOW,
        /** Fails immediately, the way a database whose connection pool is empty would. */
        BROKEN
    }

    static CustomerRepository inMemory() {
        return inMemory(Failure.NONE);
    }

    /** Class 6: the same repository, told to misbehave. */
    static CustomerRepository inMemory(Failure failure) {
        return new InMemory(failure);
    }

    /**
     * Seeded with three customers and an empty contact list. The lists are concurrent because
     * the async server dispatches tool calls on several threads, so a search can
     * genuinely overlap an add.
     */
    final class InMemory implements CustomerRepository {

        private final Failure failure;

        InMemory(Failure failure) {
            this.failure = failure;
        }

        private final List<Customer> customers = new CopyOnWriteArrayList<>(List.of(
                new Customer("CUST-1", "Acme Corp", "billing@acme.example", "ACTIVE"),
                new Customer("CUST-2", "Globex Industries", "ar@globex.example", "ACTIVE"),
                new Customer("CUST-3", "Stark Holdings Ltd", "finance@stark.example", "SUSPENDED")));

        private final List<Contact> contacts = new CopyOnWriteArrayList<>();
        private final AtomicInteger nextContactId = new AtomicInteger(1);

        @Override
        public CompletableFuture<List<Customer>> searchAsync(String query, int limit) {
            String needle = query.toLowerCase(Locale.ROOT);
            return CompletableFuture.supplyAsync(() -> {
                misbehave();
                return customers.stream()
                        .filter(c -> matches(c, needle, query))
                        // An exact id match goes first, so a limit of 1 cannot cut it off behind a
                        // customer that only mentions that id in a contact.
                        .sorted(Comparator.comparing(c -> !c.id().equalsIgnoreCase(query)))
                        .limit(limit)
                        .toList();
            });
        }

        /** Only ever does anything when Class 6 asks for a broken backend. */
        private void misbehave() {
            switch (failure) {
                case SLOW -> {
                    try {
                        Thread.sleep(Duration.ofSeconds(30));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("interrupted while pretending to be slow", e);
                    }
                }
                case BROKEN -> throw new IllegalStateException(
                        "customer-db: no connections available in pool");
                case NONE -> {
                }
            }
        }

        private boolean matches(Customer customer, String needle, String rawQuery) {
            if (customer.name().toLowerCase(Locale.ROOT).contains(needle)
                    || customer.email().toLowerCase(Locale.ROOT).contains(needle)
                    || customer.id().equalsIgnoreCase(rawQuery)) {
                return true;
            }
            return contacts.stream()
                    .filter(contact -> contact.customerId().equals(customer.id()))
                    .anyMatch(contact -> contact.name().toLowerCase(Locale.ROOT).contains(needle)
                            || contact.email().toLowerCase(Locale.ROOT).contains(needle));
        }

        @Override
        public CompletableFuture<Contact> addContactAsync(String customerId, String name, String email) {
            return CompletableFuture.supplyAsync(() -> {
                // Store the id as the customer on file spells it, so a caller who writes
                // cust-2 still adds the contact under CUST-2.
                Customer customer = customers.stream()
                        .filter(c -> c.id().equalsIgnoreCase(customerId))
                        .findFirst()
                        .orElseThrow(() -> new NoSuchElementException(
                                "no customer with id '" + customerId + "'"));
                Contact created = new Contact(
                        "CONTACT-" + nextContactId.getAndIncrement(), customer.id(), name, email);
                contacts.add(created);
                return created;
            });
        }

        @Override
        public CompletableFuture<List<Customer>> allAsync() {
            return CompletableFuture.supplyAsync(() -> List.copyOf(customers));
        }

        @Override
        public CompletableFuture<List<Contact>> contactsForAsync(String customerId) {
            return CompletableFuture.supplyAsync(() -> contacts.stream()
                    .filter(c -> c.customerId().equalsIgnoreCase(customerId))
                    .toList());
        }
    }
}
