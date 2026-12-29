package com.palisand.bones.persist.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import com.palisand.bones.persist.CommandScheme;
import com.palisand.bones.persist.Database;
import com.palisand.bones.persist.Query;
import com.palisand.bones.persist.SqliteCommands;
import com.palisand.bones.persist.test.TestModel.Animal;
import com.palisand.bones.persist.test.TestModel.Dog;
import com.palisand.bones.persist.test.TestModel.EvoV1;
import com.palisand.bones.persist.test.TestModel.EvoV2;
import com.palisand.bones.persist.test.TestModel.Item;
import com.palisand.bones.persist.test.TestModel.MappedPet;
import com.palisand.bones.persist.test.TestModel.Tag;

class SchemaUpgradeTest {

  private Set<String> getTableNames(Connection connection) throws Exception {
    Set<String> names = new HashSet<>();
    DatabaseMetaData md = connection.getMetaData();
    try (ResultSet rs = md.getTables(connection.getCatalog(), connection.getSchema(), null,
        new String[] {"TABLE"})) {
      while (rs.next()) {
        names.add(rs.getString("TABLE_NAME").toUpperCase());
      }
    }
    return names;
  }

  private Set<String> getColumnNames(Connection connection, String tableName) throws Exception {
    Set<String> names = new HashSet<>();
    DatabaseMetaData md = connection.getMetaData();
    try (ResultSet rs = md.getColumns(connection.getCatalog(), connection.getSchema(),
        tableName.toUpperCase(), null)) {
      while (rs.next()) {
        names.add(rs.getString("COLUMN_NAME").toUpperCase());
      }
    }
    return names;
  }

  @Test
  void testVerifyUpgradeAndDropAll() throws Exception {
    Class.forName("org.h2.Driver");
    try (Connection conn =
        DriverManager.getConnection("jdbc:h2:mem:schema_" + UUID.randomUUID())) {
      Database db = new Database(() -> new CommandScheme().logger(str -> {}));

      assertFalse(db.verify(conn, Item.class, Tag.class));
      db.upgrade(conn, Item.class, Tag.class);
      db.commit(conn);
      assertTrue(db.verify(conn, Item.class, Tag.class));

      Set<String> tables = getTableNames(conn);
      assertTrue(tables.contains("CUSTOMITEM"));
      assertTrue(tables.contains("TAG"));

      Set<String> itemCols = getColumnNames(conn, "CUSTOMITEM");
      assertTrue(itemCols.contains("ITEMCODE"));
      assertFalse(itemCols.contains("CODE"));
      assertFalse(itemCols.contains("TRANSIENTNOTE"));

      db.dropAll(conn);
      db.commit(conn);
      assertTrue(getTableNames(conn).isEmpty());
    }
  }

  @Test
  void testVerifyRestoresOriginalLogger() throws Exception {
    Class.forName("org.h2.Driver");
    try (Connection conn =
        DriverManager.getConnection("jdbc:h2:mem:logger_" + UUID.randomUUID())) {
      CommandScheme scheme = new CommandScheme();
      Consumer<String> originalLogger = str -> {};
      scheme.logger(originalLogger);
      Database db = new Database(() -> scheme);

      assertFalse(db.verify(conn, Tag.class));
      assertSame(originalLogger, scheme.getLogger());

      db.upgrade(conn, Tag.class);
      assertTrue(db.verify(conn, Tag.class));
      assertSame(originalLogger, scheme.getLogger());
    }
  }

  @Test
  void testSchemaEvolutionAddsAndDropsColumnsIndicesTablesAndForeignKeys() throws Exception {
    Class.forName("org.h2.Driver");
    try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:evo_" + UUID.randomUUID())) {
      Database db = new Database(() -> new CommandScheme().logger(str -> {}));

      db.upgrade(conn, EvoV1.ParentV1.class, EvoV1.ChildV1.class);
      db.commit(conn);
      assertTrue(db.verify(conn, EvoV1.ParentV1.class, EvoV1.ChildV1.class));

      Set<String> tablesV1 = getTableNames(conn);
      assertTrue(tablesV1.contains("EVOPARENT"));
      assertTrue(tablesV1.contains("EVOCHILD"));
      assertTrue(getColumnNames(conn, "EVOCHILD").contains("OLDCOLUMN"));
      assertTrue(getColumnNames(conn, "EVOCHILD").contains("PARENT_ID"));

      // Upgrading to V2 removes EvoParent table + its FK, removes oldColumn, adds newColumn
      assertFalse(db.verify(conn, EvoV2.ChildV2.class));
      db.upgrade(conn, EvoV2.ChildV2.class);
      db.commit(conn);
      assertTrue(db.verify(conn, EvoV2.ChildV2.class));

      Set<String> tablesV2 = getTableNames(conn);
      assertFalse(tablesV2.contains("EVOPARENT"));
      assertTrue(tablesV2.contains("EVOCHILD"));
      Set<String> childColsV2 = getColumnNames(conn, "EVOCHILD");
      assertTrue(childColsV2.contains("NEWCOLUMN"));
      assertFalse(childColsV2.contains("OLDCOLUMN"));
      assertFalse(childColsV2.contains("PARENT_ID"));
    }
  }

  @Test
  void testMappedSuperclassHasNoTableAndHierarchyCreatesSubtypeColumn() throws Exception {
    Class.forName("org.h2.Driver");
    try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:map_" + UUID.randomUUID())) {
      Database db = new Database(() -> new CommandScheme().logger(str -> {}));
      db.upgrade(conn, Animal.class, MappedPet.class, Dog.class);
      db.commit(conn);

      Set<String> tables = getTableNames(conn);
      assertTrue(tables.contains("ANIMAL"));
      assertTrue(tables.contains("DOG"));
      assertFalse(tables.contains("MAPPEDPET"));

      assertTrue(getColumnNames(conn, "ANIMAL").contains("SUBTYPE"));
      assertTrue(getColumnNames(conn, "DOG").contains("NICKNAME"));
    }
  }

  @Test
  void testUpgradeWithConstraintsDisabled() throws Exception {
    Class.forName("org.h2.Driver");
    try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:nofk_" + UUID.randomUUID())) {
      Database db =
          new Database(() -> new CommandScheme().logger(str -> {}).constraintsEnabled(false));
      db.upgrade(conn, EvoV1.ParentV1.class, EvoV1.ChildV1.class);
      db.commit(conn);

      DatabaseMetaData md = conn.getMetaData();
      try (ResultSet fks =
          md.getImportedKeys(conn.getCatalog(), conn.getSchema(), "EVOCHILD")) {
        assertFalse(fks.next());
      }
    }
  }

  @Test
  void testSqliteCommandsInMemoryCrud() throws Exception {
    Class.forName("org.sqlite.JDBC");
    try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:")) {
      Database db = new Database(() -> new SqliteCommands().logger(str -> {}));
      assertFalse(db.verify(conn, Tag.class));
      db.upgrade(conn, Tag.class);
      db.commit(conn);
      assertTrue(db.verify(conn, Tag.class));

      db.transaction(conn, () -> {
        Tag t = new Tag();
        t.setCode("sqlite");
        t.setLabel("SQLite DB");
        db.insert(conn, t);
      });

      db.transaction(conn, () -> {
        try (Query<Tag> q = db.newQuery(conn, Tag.class).orderBy("Tag.code")) {
          Tag found = q.next();
          assertNotNull(found);
          assertEquals("sqlite", found.getCode());
          assertEquals("SQLite DB", found.getLabel());
        }
      });

      db.dropAll(conn);
      db.commit(conn);
    }
  }

}
