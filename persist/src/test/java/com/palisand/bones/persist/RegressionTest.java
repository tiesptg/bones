package com.palisand.bones.persist;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.palisand.bones.persist.test.TestModel.Animal;
import com.palisand.bones.persist.test.TestModel.Bird;
import com.palisand.bones.persist.test.TestModel.Cat;
import com.palisand.bones.persist.test.TestModel.Department;
import com.palisand.bones.persist.test.TestModel.Dog;
import com.palisand.bones.persist.test.TestModel.Employee;
import com.palisand.bones.persist.test.TestModel.Item;

class RegressionTest {

  private Connection connection;
  private Database database;

  @BeforeEach
  void setUp() throws Exception {
    Class.forName("org.h2.Driver");
    connection = DriverManager.getConnection("jdbc:h2:mem:regression_" + UUID.randomUUID());
    database = new Database(() -> new CommandScheme().logger(str -> {}));
    database.transaction(connection, () -> database.upgrade(connection, Department.class,
        Employee.class, Animal.class, Dog.class, Cat.class, Bird.class, Item.class));
  }

  @AfterEach
  void tearDown() throws Exception {
    if (connection != null && !connection.isClosed()) {
      connection.close();
    }
  }

  // Bug 1: Scalar queries should read the "result" alias rather than froms.first().
  @Test
  void scalarQueriesReturnValuesInsteadOfNull() throws Exception {
    database.transaction(connection, () -> {
      Department eng = new Department();
      eng.setName("Engineering");
      eng = database.insert(connection, eng);

      Department sales = new Department();
      sales.setName("Sales");
      database.insert(connection, sales);

      Employee alice = new Employee();
      alice.setName("Alice");
      alice.setDepartment(eng);
      database.insert(connection, alice);
    });

    database.transaction(connection, () -> {
      try (Query<Integer> countQuery = database.newQuery(connection, Integer.class)
          .select("count(*)").from(Employee.class)) {
        assertEquals(Integer.valueOf(1), countQuery.next());
      }

      try (Query<String> nameQuery = database.newQuery(connection, String.class)
          .select("name").from(Department.class).orderBy("name")) {
        assertEquals(List.of("Engineering", "Sales"), nameQuery.toList());
      }
    });
  }

  // Bug 2: refresh() on a subclass must qualify subtype with the root table alias.
  @Test
  void refreshOnSubclassGeneratesValidSql() throws Exception {
    Dog inserted = (Dog) database.transactionWithResult(connection, () -> {
      Dog d = new Dog();
      d.setName("Rex");
      d.setNickname("Rexy");
      d.setBreed("Labrador");
      return database.insert(connection, d);
    });

    database.transaction(connection, () -> {
      Dog probe = new Dog();
      probe.setOid(inserted.getOid());
      Dog loaded = database.refresh(connection, probe);
      assertEquals("Rex", loaded.getName());
      assertEquals("Rexy", loaded.getNickname());
      assertEquals("Labrador", loaded.getBreed());
    });
  }

  // Bug 3: refresh() of a cached subclass via a base-class probe must preserve identity
  // and populate the subclass fields from the right ResultSet columns.
  @Test
  void refreshCachedSubclassViaBaseProbePreservesIdentityAndFields() throws Exception {
    database.transaction(connection, () -> {
      Bird bird = new Bird();
      bird.setName("Tweety");
      bird.setWingspan(15);
      database.insert(connection, bird);

      Cat cat = new Cat();
      cat.setName("Mittens");
      cat.setNickname("Mitty");
      cat.setIndoor(true);
      database.insert(connection, cat);

      Dog dog = new Dog();
      dog.setName("Rex");
      dog.setNickname("Rexy");
      dog.setBreed("Labrador");
      dog = database.insert(connection, dog);

      Animal probe = new Animal();
      probe.setOid(dog.getOid());
      Animal refreshed = database.refresh(connection, probe);

      assertSame(dog, refreshed);
      assertEquals("Rex", dog.getName());
      assertEquals("Rexy", dog.getNickname());
      assertEquals("Labrador", dog.getBreed());
    });
  }

  // Bug 4: Short/Byte incrementers must preserve Short/Byte rather than widening to Integer.
  @Test
  void shortAndByteIncrementersPreserveExactType() {
    CommandScheme cs = new CommandScheme();

    Object nextPrimShort = cs.getIncrementer(short.class).apply((short) 1);
    assertInstanceOf(Short.class, nextPrimShort);
    assertEquals((short) 2, nextPrimShort);

    Object nextBoxedShort = cs.getIncrementer(Short.class).apply(Short.valueOf((short) 1));
    assertInstanceOf(Short.class, nextBoxedShort);
    assertEquals(Short.valueOf((short) 2), nextBoxedShort);

    Object nextPrimByte = cs.getIncrementer(byte.class).apply((byte) 1);
    assertInstanceOf(Byte.class, nextPrimByte);
    assertEquals((byte) 2, nextPrimByte);

    Object nextBoxedByte = cs.getIncrementer(Byte.class).apply(Byte.valueOf((byte) 1));
    assertInstanceOf(Byte.class, nextBoxedByte);
    assertEquals(Byte.valueOf((byte) 2), nextBoxedByte);
  }

  // Bug 5: Double.class setter must be registered in CommandScheme.STMT_SETTERS.
  @Test
  void doubleWrapperSetterIsRegisteredAndWorksInQuery() throws Exception {
    CommandScheme cs = new CommandScheme();
    AtomicReference<Object> captured = new AtomicReference<>();
    PreparedStatement stmt = (PreparedStatement) Proxy.newProxyInstance(
        PreparedStatement.class.getClassLoader(), new Class<?>[] {PreparedStatement.class},
        (proxy, method, args) -> {
          if ("setDouble".equals(method.getName())) {
            captured.set(args[1]);
          }
          return null;
        });

    assertNotNull(cs.getStmtSetter(Double.class));
    cs.getStmtSetter(Double.class).set(stmt, 1, Double.valueOf(3.5));
    assertEquals(3.5, captured.get());

    database.transaction(connection, () -> {
      Item item = new Item();
      item.setCode("D-1");
      item.setName("Heavy");
      item.setWeight(3.5);
      database.insert(connection, item);
    });

    database.transaction(connection, () -> {
      try (Query<Item> q = database.newQuery(connection, Item.class)
          .where("#Item.weight = ?", Double.valueOf(3.5)).orderBy("Item.id")) {
        List<Item> list = q.toList();
        assertEquals(1, list.size());
        assertEquals("D-1", list.get(0).getCode());
      }
    });
  }

  // Bug 6a: joinReturnsAlias loops i < parts.length - 2, skipping intermediate hops for 3+ segments.
  @Test
  void multiHopJoinWithThreeSegmentsTraversesIntermediateRole() throws Exception {
    database.transaction(connection, () -> {
      Department sales = new Department();
      sales.setName("Sales");
      sales = database.insert(connection, sales);

      Department eng = new Department();
      eng.setName("Engineering");
      eng = database.insert(connection, eng);

      Employee alice = new Employee();
      alice.setName("Alice");
      alice.setDepartment(sales);
      alice = database.insert(connection, alice);

      Employee bob = new Employee();
      bob.setName("Bob");
      bob.setDepartment(eng);
      bob.setManager(alice);
      database.insert(connection, bob);
    });

    database.transaction(connection, () -> {
      try (Query<Employee> q = database.newQuery(connection, Employee.class, "e")
          .join("#e.manager.department", "mdept")
          .where("#e.name = ? AND #mdept.name = ?", "Bob", "Sales")
          .orderBy("e.oid")) {
        List<Employee> list = q.toList();
        assertEquals(1, list.size());
        assertEquals("Bob", list.get(0).getName());
      }
    });
  }

  // Bug 6b: Null foreign key binding on insert and update must use JDBC SQL types.
  @Test
  void nullForeignKeyBindingWorksOnInsertAndUpdate() throws Exception {
    Department eng = (Department) database.transactionWithResult(connection, () -> {
      Department d = new Department();
      d.setName("Engineering");
      return database.insert(connection, d);
    });

    Employee insertedNulls = (Employee) database.transactionWithResult(connection, () -> {
      Employee e = new Employee();
      e.setName("NoLinks");
      e.setDepartment(null);
      e.setManager(null);
      return database.insert(connection, e);
    });

    database.transaction(connection, () -> {
      Employee probe = new Employee();
      probe.setOid(insertedNulls.getOid());
      Employee loaded = database.refresh(connection, probe);
      assertNull(loaded.getDepartment());
      assertNull(loaded.getManager());

      loaded.setDepartment(eng);
      database.update(connection, loaded);
    });

    database.transaction(connection, () -> {
      Employee probe = new Employee();
      probe.setOid(insertedNulls.getOid());
      Employee loaded = database.refresh(connection, probe);
      assertNotNull(loaded.getDepartment());

      loaded.setDepartment(null);
      loaded.setManager(null);
      database.update(connection, loaded);
    });

    database.transaction(connection, () -> {
      Employee probe = new Employee();
      probe.setOid(insertedNulls.getOid());
      Employee loaded = database.refresh(connection, probe);
      assertNull(loaded.getDepartment());
      assertNull(loaded.getManager());
    });
  }

  // Bug 6c: CommandScheme.log(String) must safely handle a null logger.
  @Test
  void logWithoutConfiguredLoggerDoesNotThrow() {
    CommandScheme cs = new CommandScheme();
    assertNull(cs.getLogger());
    assertDoesNotThrow(() -> cs.log("SELECT 1"));
  }

  // Bug 6d: Database.rollback() must clear the connection cache just like commit().
  @Test
  void rollbackClearsConnectionCache() throws Exception {
    Department inserted = (Department) database.transactionWithResult(connection, () -> {
      Department d = new Department();
      d.setName("Original");
      return database.insert(connection, d);
    });

    connection.setAutoCommit(false);
    Department probe1 = new Department();
    probe1.setOid(inserted.getOid());
    Department cachedBeforeRollback = database.refresh(connection, probe1);
    cachedBeforeRollback.setName("Dirty");
    database.rollback(connection);

    connection.setAutoCommit(false);
    Department probe2 = new Department();
    probe2.setOid(inserted.getOid());
    Department loadedAfterRollback = database.refresh(connection, probe2);
    database.rollback(connection);

    assertNotSame(cachedBeforeRollback, loadedAfterRollback);
    assertEquals("Original", loadedAfterRollback.getName());
  }

  // Bug 6e: PostgresqlCommands static initializer must not mutate CommandScheme's global maps.
  @Test
  void postgresqlCommandsDoesNotMutateBaseCommandSchemeUuidSetter() throws Exception {
    new PostgresqlCommands();
    CommandScheme base = new CommandScheme();
    UUID id = UUID.randomUUID();
    AtomicReference<String> methodCalled = new AtomicReference<>();
    PreparedStatement stmt = (PreparedStatement) Proxy.newProxyInstance(
        PreparedStatement.class.getClassLoader(), new Class<?>[] {PreparedStatement.class},
        (proxy, method, args) -> {
          methodCalled.set(method.getName());
          return null;
        });

    base.getStmtSetter(UUID.class).set(stmt, 1, id);
    assertEquals("setString", methodCalled.get());
  }

  // Bug 6e: MsSqlServerCommands static initializer must not mutate CommandScheme's global maps.
  @Test
  void msSqlServerCommandsDoesNotMutateBaseCommandSchemeBigIntegerSetter() throws Exception {
    new MsSqlServerCommands();
    CommandScheme base = new CommandScheme();
    AtomicReference<Object> capturedValue = new AtomicReference<>();
    PreparedStatement stmt = (PreparedStatement) Proxy.newProxyInstance(
        PreparedStatement.class.getClassLoader(), new Class<?>[] {PreparedStatement.class},
        (proxy, method, args) -> {
          if ("setObject".equals(method.getName())) {
            capturedValue.set(args[1]);
          }
          return null;
        });

    base.getStmtSetter(BigInteger.class).set(stmt, 1, BigInteger.TEN);
    assertInstanceOf(BigInteger.class, capturedValue.get());
  }

}
