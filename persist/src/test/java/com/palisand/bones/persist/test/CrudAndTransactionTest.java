package com.palisand.bones.persist.test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.palisand.bones.persist.CommandScheme;
import com.palisand.bones.persist.Database;
import com.palisand.bones.persist.Query;
import com.palisand.bones.persist.StaleObjectException;
import com.palisand.bones.persist.test.TestModel.Animal;
import com.palisand.bones.persist.test.TestModel.Badge;
import com.palisand.bones.persist.test.TestModel.Bird;
import com.palisand.bones.persist.test.TestModel.Cat;
import com.palisand.bones.persist.test.TestModel.Department;
import com.palisand.bones.persist.test.TestModel.Dog;
import com.palisand.bones.persist.test.TestModel.Employee;
import com.palisand.bones.persist.test.TestModel.Item;
import com.palisand.bones.persist.test.TestModel.SkillAssignment;
import com.palisand.bones.persist.test.TestModel.Status;
import com.palisand.bones.persist.test.TestModel.Tag;

class CrudAndTransactionTest {

  private Connection connection;
  private Database database;
  private List<String> loggedSql;

  @BeforeEach
  void setUp() throws Exception {
    Class.forName("org.h2.Driver");
    connection = DriverManager.getConnection("jdbc:h2:mem:crud_" + UUID.randomUUID());
    loggedSql = new ArrayList<>();
    database = new Database(() -> new CommandScheme().logger(loggedSql::add));
    database.transaction(connection, () -> database.upgrade(connection, Item.class, Tag.class,
        Department.class, Employee.class, Badge.class, SkillAssignment.class, Animal.class,
        Dog.class, Cat.class, Bird.class));
  }

  @AfterEach
  void tearDown() throws Exception {
    if (connection != null && !connection.isClosed()) {
      connection.close();
    }
  }

  @Test
  void testGetDatabaseName() throws Exception {
    assertNotNull(database.getDatabaseName(connection));
  }

  @Test
  void testInsertRefreshUpdateDeleteWithAllSupportedTypes() throws Exception {
    LocalDate release = LocalDate.of(2025, 4, 15);
    LocalDateTime updatedAt = LocalDateTime.of(2025, 4, 15, 10, 30, 0);
    OffsetDateTime createdAt = OffsetDateTime.of(2025, 4, 15, 10, 30, 0, 0, ZoneOffset.UTC);
    Time openTime = Time.valueOf(LocalTime.of(9, 15, 0));
    Date legacyDate = Date.valueOf(release);
    byte[] payload = new byte[] {1, 2, 3, 4, 5};
    UUID extId = UUID.randomUUID();

    Item inserted = (Item) database.transactionWithResult(connection, () -> {
      Item item = new Item();
      item.setCode("ITM-001");
      item.setName("Widget");
      item.setStatus(Status.ACTIVE);
      item.setEnabled(true);
      item.setFeatured(Boolean.TRUE);
      item.setPriority((short) 7);
      item.setQuantity(42);
      item.setOptionalCount(100);
      item.setPrice(new BigDecimal("19.995"));
      item.setWeight(3.5);
      item.setReleaseDate(release);
      item.setUpdatedAt(updatedAt);
      item.setCreatedAt(createdAt);
      item.setOpenTime(openTime);
      item.setLegacyDate(legacyDate);
      item.setPayload(payload);
      item.setExternalId(extId);
      item.setTransientNote("should-not-persist");
      return database.insert(connection, item);
    });

    assertTrue(inserted.getId() > 0);

    database.transaction(connection, () -> {
      Item probe = new Item();
      probe.setId(inserted.getId());
      Item loaded = database.refresh(connection, probe);

      assertEquals("ITM-001", loaded.getCode());
      assertEquals("Widget", loaded.getName());
      assertEquals(Status.ACTIVE, loaded.getStatus());
      assertTrue(loaded.isEnabled());
      assertEquals(Boolean.TRUE, loaded.getFeatured());
      assertEquals((short) 7, loaded.getPriority());
      assertEquals(42, loaded.getQuantity());
      assertEquals(100, loaded.getOptionalCount());
      assertEquals(0, new BigDecimal("19.995").compareTo(loaded.getPrice()));
      assertEquals(3.5, loaded.getWeight(), 0.0001);
      assertEquals(release, loaded.getReleaseDate());
      assertEquals(updatedAt, loaded.getUpdatedAt());
      assertEquals(createdAt.toInstant(), loaded.getCreatedAt().toInstant());
      assertEquals(openTime, loaded.getOpenTime());
      assertEquals(legacyDate, loaded.getLegacyDate());
      assertArrayEquals(payload, loaded.getPayload());
      assertEquals(extId, loaded.getExternalId());
      assertNull(loaded.getTransientNote());

      loaded.setName("Updated Widget");
      loaded.setStatus(null);
      loaded.setOptionalCount(null);
      loaded.setEnabled(false);
      loaded.setFeatured(Boolean.FALSE);
      database.update(connection, loaded);
    });

    database.transaction(connection, () -> {
      Item probe = new Item();
      probe.setId(inserted.getId());
      Item reloaded = database.refresh(connection, probe);
      assertEquals("Updated Widget", reloaded.getName());
      assertNull(reloaded.getStatus());
      assertNull(reloaded.getOptionalCount());
      assertFalse(reloaded.isEnabled());
      assertEquals(Boolean.FALSE, reloaded.getFeatured());

      database.delete(connection, reloaded);
    });

    database.transaction(connection, () -> {
      try (Query<Item> q = database.newQuery(connection, Item.class)
          .where("#Item.id = ?", inserted.getId()).orderBy("Item.id")) {
        assertTrue(q.toList().isEmpty());
      }
    });
  }

  @Test
  void testRefreshNullReturnsNull() throws Exception {
    assertNull(database.refresh(connection, null));
  }

  @Test
  void testNonGeneratedStringPrimaryKeyWithoutVersion() throws Exception {
    database.transaction(connection, () -> {
      Tag tag = new Tag();
      tag.setCode("java");
      tag.setLabel("Java Language");
      database.insert(connection, tag);
    });

    database.transaction(connection, () -> {
      Tag probe = new Tag();
      probe.setCode("java");
      Tag loaded = database.refresh(connection, probe);
      assertEquals("Java Language", loaded.getLabel());
      loaded.setLabel("Java 21");
      database.update(connection, loaded);
    });

    database.transaction(connection, () -> {
      Tag probe = new Tag();
      probe.setCode("java");
      assertEquals("Java 21", database.refresh(connection, probe).getLabel());
      database.delete(connection, probe);
    });

    database.transaction(connection, () -> {
      try (Query<Tag> q = database.newQuery(connection, Tag.class).orderBy("Tag.code")) {
        assertTrue(q.toList().isEmpty());
      }
    });
  }

  @Test
  void testCompositePrimaryKeyEntityCrud() throws Exception {
    Employee emp = (Employee) database.transactionWithResult(connection, () -> {
      Employee e = new Employee();
      e.setName("Alice");
      e.setSalary(100);
      e = database.insert(connection, e);

      Tag t = new Tag();
      t.setCode("sql");
      t.setLabel("SQL");
      t = database.insert(connection, t);

      SkillAssignment sa = new SkillAssignment();
      sa.setEmployee(e);
      sa.setTag(t);
      sa.setLevel(3);
      database.insert(connection, sa);
      return e;
    });

    database.transaction(connection, () -> {
      Tag t = new Tag();
      t.setCode("sql");
      SkillAssignment sa = new SkillAssignment();
      sa.setEmployee(emp);
      sa.setTag(t);
      sa = database.refresh(connection, sa);
      assertEquals(3, sa.getLevel());

      sa.setLevel(5);
      database.update(connection, sa);
    });

    database.transaction(connection, () -> {
      Tag t = new Tag();
      t.setCode("sql");
      SkillAssignment sa = new SkillAssignment();
      sa.setEmployee(emp);
      sa.setTag(t);
      sa = database.refresh(connection, sa);
      assertEquals(5, sa.getLevel());
      database.delete(connection, sa);
    });

    database.transaction(connection, () -> {
      try (Query<SkillAssignment> q = database.newQuery(connection, SkillAssignment.class)
          .orderBy("SkillAssignment.employee_oid, SkillAssignment.tag_code")) {
        assertTrue(q.toList().isEmpty());
      }
    });
  }

  @Test
  void testVersionLifecycleAndStaleObjectExceptionOnUpdateAndDelete() throws Exception {
    Department dept = (Department) database.transactionWithResult(connection, () -> {
      Department d = new Department();
      d.setName("Engineering");
      d = database.insert(connection, d);
      assertEquals(1, d.getOversion());
      return d;
    });

    database.transaction(connection, () -> {
      dept.setName("Platform Engineering");
      Department updated = database.update(connection, dept);
      assertEquals(2, updated.getOversion());
    });

    // Stale update throws StaleObjectException
    Department staleForUpdate = new Department();
    staleForUpdate.setOid(dept.getOid());
    staleForUpdate.setOversion(1);
    staleForUpdate.setName("Stale Name");
    assertThrows(StaleObjectException.class,
        () -> database.transaction(connection, () -> database.update(connection, staleForUpdate)));

    // Stale delete throws StaleObjectException
    Department staleForDelete = new Department();
    staleForDelete.setOid(dept.getOid());
    staleForDelete.setOversion(1);
    assertThrows(StaleObjectException.class,
        () -> database.transaction(connection, () -> database.delete(connection, staleForDelete)));

    // Valid delete with minimal object (only oid + version)
    database.transaction(connection, () -> {
      Department minimal = new Department();
      minimal.setOid(dept.getOid());
      minimal.setOversion(2);
      database.delete(connection, minimal);
    });

    database.transaction(connection, () -> {
      try (Query<Department> q = database.newQuery(connection, Department.class)
          .orderBy("Department.oid")) {
        assertTrue(q.toList().isEmpty());
      }
    });
  }

  @Test
  void testTransactionCacheIdentityAndClearOnCommit() throws Exception {
    Department inserted = (Department) database.transactionWithResult(connection, () -> {
      Department d = new Department();
      d.setName("Sales");
      return database.insert(connection, d);
    });

    Department firstTxInstance = (Department) database.transactionWithResult(connection, () -> {
      Department probe1 = new Department();
      probe1.setOid(inserted.getOid());
      Department loaded1 = database.refresh(connection, probe1);

      Department probe2 = new Department();
      probe2.setOid(inserted.getOid());
      Department loaded2 = database.refresh(connection, probe2);
      assertSame(loaded1, loaded2);

      Department copy = new Department();
      copy.setOid(inserted.getOid());
      copy.setOversion(loaded1.getOversion());
      copy.setName("Enterprise Sales");
      Department updated = database.update(connection, copy);
      assertSame(loaded1, updated);
      assertEquals("Enterprise Sales", loaded1.getName());
      return loaded1;
    });

    // After commit, cache is cleared so a new refresh returns a different instance
    Department secondTxInstance = (Department) database.transactionWithResult(connection, () -> {
      Department probe = new Department();
      probe.setOid(inserted.getOid());
      return database.refresh(connection, probe);
    });
    assertNotSame(firstTxInstance, secondTxInstance);
    assertNotEquals(System.identityHashCode(firstTxInstance),
        System.identityHashCode(secondTxInstance));
    assertEquals("Enterprise Sales", secondTxInstance.getName());
  }

  @Test
  void testTransactionRollbackOnSqlExceptionAndCheckedException() throws Exception {
    assertThrows(SQLException.class, () -> database.transaction(connection, () -> {
      Department d = new Department();
      d.setName("RolledBackSql");
      database.insert(connection, d);
      throw new SQLException("boom");
    }));

    assertThrows(SQLException.class, () -> database.transaction(connection, () -> {
      Department d = new Department();
      d.setName("RolledBackChecked");
      database.insert(connection, d);
      throw new IllegalStateException("checked/runtime boom");
    }));

    assertThrows(SQLException.class, () -> database.transactionWithResult(connection, () -> {
      Department d = new Department();
      d.setName("RolledBackResult");
      database.insert(connection, d);
      throw new Exception("result boom");
    }));

    database.transaction(connection, () -> {
      try (Query<Department> q = database.newQuery(connection, Department.class)
          .orderBy("Department.oid")) {
        assertTrue(q.toList().isEmpty());
      }
    });
  }

  @Test
  void testPolymorphicRefreshReturnsActualSubclass() throws Exception {
    Dog dog = (Dog) database.transactionWithResult(connection, () -> {
      Dog d = new Dog();
      d.setName("Rex");
      d.setNickname("Rexy");
      d.setBreed("Shepherd");
      return database.insert(connection, d);
    });

    database.transaction(connection, () -> {
      Animal probe = new Animal();
      probe.setOid(dog.getOid());
      Animal refreshed = database.refresh(connection, probe);
      assertInstanceOf(Dog.class, refreshed);
      Dog loadedDog = (Dog) refreshed;
      assertEquals("Rex", loadedDog.getName());
      assertEquals("Rexy", loadedDog.getNickname());
      assertEquals("Shepherd", loadedDog.getBreed());

      // Refreshing again with a base Animal probe returns an equal Dog
      Animal probe2 = new Animal();
      probe2.setOid(dog.getOid());
      Animal refreshedAgain = database.refresh(connection, probe2);
      assertInstanceOf(Dog.class, refreshedAgain);
      assertEquals(loadedDog, refreshedAgain);

      // Deleting subclass removes both Dog and Animal rows
      database.delete(connection, loadedDog);
    });

    database.transaction(connection, () -> {
      try (Query<Animal> q = database.newQuery(connection, Animal.class).orderBy("Animal.oid")) {
        assertTrue(q.toList().isEmpty());
      }
    });
  }

  @Test
  void testRegisterWithoutUpgrade() throws Exception {
    try (Connection otherConn =
        DriverManager.getConnection("jdbc:h2:mem:reg_" + UUID.randomUUID())) {
      Database otherDb = new Database(() -> new CommandScheme().logger(str -> {}));
      otherDb.register(otherConn, Tag.class);
      assertNotNull(otherDb.getDatabaseName(otherConn));
    }
  }

  @Test
  void testSqlLoggingReceivesStatements() throws Exception {
    loggedSql.clear();
    database.transaction(connection, () -> {
      Tag t = new Tag();
      t.setCode("log");
      t.setLabel("Logged");
      database.insert(connection, t);
    });
    assertFalse(loggedSql.isEmpty());
    assertTrue(loggedSql.stream().anyMatch(s -> s.startsWith("INSERT INTO Tag")));
  }

}
