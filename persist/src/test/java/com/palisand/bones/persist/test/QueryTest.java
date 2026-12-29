package com.palisand.bones.persist.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.palisand.bones.persist.CommandScheme;
import com.palisand.bones.persist.Database;
import com.palisand.bones.persist.Query;
import com.palisand.bones.persist.test.TestModel.Animal;
import com.palisand.bones.persist.test.TestModel.Bird;
import com.palisand.bones.persist.test.TestModel.Cat;
import com.palisand.bones.persist.test.TestModel.Department;
import com.palisand.bones.persist.test.TestModel.Dog;
import com.palisand.bones.persist.test.TestModel.Employee;
import com.palisand.bones.persist.test.TestModel.Owner;
import com.palisand.bones.persist.test.TestModel.Tag;

class QueryTest {

  public record DeptCount(String name, int count) {
  }

  public record SingleName(String name) {
  }

  public record EmpDept(Employee emp, Department dept) {
  }

  private Connection connection;
  private Database database;
  private Department eng;
  private Department sales;
  private Employee alice;
  private Employee bob;
  private Employee carol;
  private Employee dave;
  private Dog rex;
  private Cat mittens;
  private Bird tweety;

  @BeforeEach
  void setUp() throws Exception {
    Class.forName("org.h2.Driver");
    connection = DriverManager.getConnection("jdbc:h2:mem:query_" + UUID.randomUUID());
    database = new Database(() -> new CommandScheme().logger(str -> {}));
    database.transaction(connection, () -> {
      database.upgrade(connection, Department.class, Employee.class, Animal.class, Dog.class,
          Cat.class, Bird.class, Owner.class, Tag.class);

      eng = new Department();
      eng.setName("Engineering");
      eng = database.insert(connection, eng);

      sales = new Department();
      sales.setName("Sales");
      sales = database.insert(connection, sales);

      alice = new Employee();
      alice.setName("Alice");
      alice.setSalary(120);
      alice.setDepartment(eng);
      alice = database.insert(connection, alice);

      bob = new Employee();
      bob.setName("Bob");
      bob.setSalary(90);
      bob.setDepartment(eng);
      bob.setManager(alice);
      bob = database.insert(connection, bob);

      carol = new Employee();
      carol.setName("Carol");
      carol.setSalary(80);
      carol.setDepartment(sales);
      carol = database.insert(connection, carol);

      dave = new Employee();
      dave.setName("Dave");
      dave.setSalary(70);
      dave = database.insert(connection, dave);

      rex = new Dog();
      rex.setName("Rex");
      rex.setNickname("Rexy");
      rex.setBreed("Labrador");
      rex = database.insert(connection, rex);

      mittens = new Cat();
      mittens.setName("Mittens");
      mittens.setNickname("Mitty");
      mittens.setIndoor(true);
      mittens = database.insert(connection, mittens);

      tweety = new Bird();
      tweety.setName("Tweety");
      tweety.setWingspan(15);
      tweety = database.insert(connection, tweety);

      Owner o1 = new Owner();
      o1.setName("OwnerOfDog");
      o1.setPet(rex);
      database.insert(connection, o1);

      Owner o2 = new Owner();
      o2.setName("OwnerOfCat");
      o2.setPet(mittens);
      database.insert(connection, o2);
    });
  }

  @AfterEach
  void tearDown() throws Exception {
    if (connection != null && !connection.isClosed()) {
      connection.close();
    }
  }

  @Test
  void testOrderByAndWhereConditions() throws Exception {
    database.transaction(connection, () -> {
      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .where("#Employee.salary >= ?", 90).orderBy("Employee.salary desc")) {
        List<Employee> list = q.toList();
        assertEquals(2, list.size());
        assertEquals("Alice", list.get(0).getName());
        assertEquals("Bob", list.get(1).getName());
      }

      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .where("#Employee.salary between ? and ?", 75, 95).orderBy("Employee.name")) {
        List<Employee> list = q.toList();
        assertEquals(2, list.size());
        assertEquals("Bob", list.get(0).getName());
        assertEquals("Carol", list.get(1).getName());
      }

      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .where("#Employee.name in (?, ?)", "Alice", "Dave").orderBy("Employee.name")) {
        List<Employee> list = q.toList();
        assertEquals(2, list.size());
        assertEquals("Alice", list.get(0).getName());
        assertEquals("Dave", list.get(1).getName());
      }

      // Entity parameter binds primary key
      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .where("#Employee.department = ?", eng).orderBy("Employee.name")) {
        List<Employee> list = q.toList();
        assertEquals(2, list.size());
        assertEquals("Alice", list.get(0).getName());
        assertEquals("Bob", list.get(1).getName());
      }
    });
  }

  @Test
  void testExplicitAlias() throws Exception {
    database.transaction(connection, () -> {
      try (Query<Employee> q = database.newQuery(connection, Employee.class, "e")
          .where("#e.name = ?", "Carol").orderBy("e.oid")) {
        Employee found = q.next();
        assertNotNull(found);
        assertEquals("Carol", found.getName());
        assertNull(q.next());
      }
    });
  }

  @Test
  void testImplicitJoinsAndOppositeRoleAndSubclassCast() throws Exception {
    database.transaction(connection, () -> {
      // Child -> parent
      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .where("#Employee.department.name = ?", "Sales").orderBy("Employee.name")) {
        List<Employee> list = q.toList();
        assertEquals(1, list.size());
        assertEquals("Carol", list.get(0).getName());
      }

      // 2-hop: manager -> department
      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .where("#Employee.manager.department.name = ?", "Engineering").orderBy("Employee.name")) {
        List<Employee> list = q.toList();
        assertEquals(1, list.size());
        assertEquals("Bob", list.get(0).getName());
      }

      // Parent -> child (opposite collection role)
      try (Query<Department> q = database.newQuery(connection, Department.class)
          .where("#Department.employees.name = ?", "Alice").orderBy("Department.oid")) {
        List<Department> list = q.toList();
        assertEquals(1, list.size());
        assertEquals("Engineering", list.get(0).getName());
      }

      // Subclass cast with '|'
      try (Query<Owner> q = database.newQuery(connection, Owner.class)
          .where("#Owner.pet|Dog.breed = ?", "Labrador").orderBy("Owner.oid")) {
        List<Owner> list = q.toList();
        assertEquals(1, list.size());
        assertEquals("OwnerOfDog", list.get(0).getName());
      }
    });
  }

  @Test
  void testSelectJoinPopulatesRelatedObjectsIncludingNull() throws Exception {
    database.transaction(connection, () -> {
      try (Query<Employee> q = database.newQuery(connection, Employee.class, "emp")
          .selectJoin("#emp.department", Department.class, "dept").orderBy("emp.name")) {
        List<Employee> list = q.toList();
        assertEquals(4, list.size());
        assertEquals("Engineering", list.get(0).getDepartment().getName());
        assertEquals("Engineering", list.get(1).getDepartment().getName());
        assertEquals("Sales", list.get(2).getDepartment().getName());
        assertNull(list.get(3).getDepartment());
      }
    });
  }

  @Test
  void testRecordProjectionWithJoinedEntities() throws Exception {
    database.transaction(connection, () -> {
      try (Query<EmpDept> q = database.newQuery(connection, EmpDept.class)
          .join("#emp.department", "dept").orderBy("emp.name")) {
        List<EmpDept> list = q.toList();
        assertEquals(4, list.size());
        assertEquals("Alice", list.get(0).emp().getName());
        assertEquals("Engineering", list.get(0).dept().getName());
        assertEquals("Dave", list.get(3).emp().getName());
        assertNull(list.get(3).dept());
      }
    });
  }

  @Test
  void testAggregateGroupByHavingAndAsRewriteQueries() throws Exception {
    database.transaction(connection, () -> {
      // Explicit "AS" clause is rewritten to target record component alias
      try (Query<SingleName> q = database.newQuery(connection, SingleName.class)
          .select("name AS ignored").from(Department.class).orderBy("name")) {
        List<String> names = q.toList().stream().map(SingleName::name).toList();
        assertEquals(List.of("Engineering", "Sales"), names);
      }

      try (Query<DeptCount> q = database.newQuery(connection, DeptCount.class)
          .select("d.name", "count(*)").from(Department.class, "d").join("#d.employees", "e")
          .groupBy("d.name").orderBy("d.name")) {
        List<DeptCount> counts = q.toList();
        assertEquals(2, counts.size());
        assertEquals(new DeptCount("Engineering", 2), counts.get(0));
        assertEquals(new DeptCount("Sales", 1), counts.get(1));
      }

      try (Query<DeptCount> q = database.newQuery(connection, DeptCount.class)
          .select("d.name", "count(*)").from(Department.class, "d").join("#d.employees", "e")
          .groupBy("d.name").having("count(*) > ?", 1).orderBy("d.name")) {
        List<DeptCount> counts = q.toList();
        assertEquals(1, counts.size());
        assertEquals(new DeptCount("Engineering", 2), counts.get(0));
      }
    });
  }

  @Test
  void testPagingNavigation() throws Exception {
    database.transaction(connection, () -> {
      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .orderBy("Employee.name").rowsPerPage(2)) {
        assertEquals(2, q.getRowsPerPage());
        assertEquals(1, q.getPage());

        List<Employee> page1 = q.pageToList();
        assertEquals(List.of("Alice", "Bob"), page1.stream().map(Employee::getName).toList());
        assertFalse(q.isLastPage());

        assertTrue(q.nextPage());
        assertEquals(2, q.getPage());
        List<Employee> page2 = q.pageToList();
        assertEquals(List.of("Carol", "Dave"), page2.stream().map(Employee::getName).toList());
        assertFalse(q.isLastPage()); // exact boundary: 2 rows == rowsPerPage

        assertTrue(q.nextPage());
        List<Employee> page3 = q.pageToList();
        assertTrue(page3.isEmpty());
        assertTrue(q.isLastPage());
        assertFalse(q.nextPage());

        // jump back to first page
        q.firstPage();
        assertEquals(1, q.getPage());
        assertEquals("Alice", q.next().getName());

        // explicit page(2) after firstPage does not re-execute inside pageToList()
        q.page(2);
        List<Employee> remaining = q.pageToList();
        assertEquals(List.of("Bob"), remaining.stream().map(Employee::getName).toList());
      }

      try (Query<Employee> q = database.newQuery(connection, Employee.class)
          .orderBy("Employee.name").rowsPerPage(2).page(2)) {
        List<Employee> page2 = q.pageToList();
        assertEquals(List.of("Carol", "Dave"), page2.stream().map(Employee::getName).toList());
      }
    });
  }

  @Test
  void testInheritancePolymorphicQueryAndMappedSuperclass() throws Exception {
    database.transaction(connection, () -> {
      try (Query<Animal> q = database.newQuery(connection, Animal.class).orderBy("Animal.name")) {
        List<Animal> animals = q.toList();
        assertEquals(3, animals.size());
        assertInstanceOf(Cat.class, animals.get(0));
        assertEquals("Mitty", ((Cat) animals.get(0)).getNickname());
        assertTrue(((Cat) animals.get(0)).isIndoor());

        assertInstanceOf(Dog.class, animals.get(1));
        assertEquals("Rexy", ((Dog) animals.get(1)).getNickname());
        assertEquals("Labrador", ((Dog) animals.get(1)).getBreed());

        assertInstanceOf(Bird.class, animals.get(2));
        assertEquals(15, ((Bird) animals.get(2)).getWingspan());
      }

      try (Query<Dog> q = database.newQuery(connection, Dog.class).orderBy("Dog.oid")) {
        List<Dog> dogs = q.toList();
        assertEquals(1, dogs.size());
        assertEquals("Rex", dogs.get(0).getName());
      }
    });
  }

  @Test
  void testQueryErrorCases() throws Exception {
    database.transaction(connection, () -> {
      assertThrows(SQLException.class, () -> database.newQuery(connection, Employee.class)
          .join("emp.department", "d"));

      assertThrows(NullPointerException.class, () -> database.newQuery(connection, Employee.class)
          .join("#Employee.department", null));

      assertThrows(NullPointerException.class, () -> database.newQuery(connection, Integer.class)
          .from(Employee.class, null));

      assertThrows(SQLException.class, () -> database.newQuery(connection, Employee.class)
          .join("#unknown.department", "d"));

      assertThrows(SQLException.class, () -> database.newQuery(connection, Employee.class)
          .join("#Employee.nonExistentRole", "d"));

      assertThrows(SQLException.class, () -> database.newQuery(connection, Owner.class)
          .join("#Owner.pet|Dog|Extra", "p"));

      assertThrows(SQLException.class, () -> database.newQuery(connection, String.class)
          .select("name", "salary").from(Employee.class));
    });
  }

}
