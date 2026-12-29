package com.palisand.bones.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.JDBCType;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import com.palisand.bones.persist.CommandScheme.Separator;
import com.palisand.bones.persist.Database.DbClass;
import com.palisand.bones.persist.Database.DbField;

class CommandSchemeTest {

  enum SampleEnum {
    ONE, TWO_LONGER
  }

  private static DbField fieldOfType(Class<?> type, int size, int scale) {
    DbField field = new DbField() {
      @Override
      Class<?> getType() {
        return type;
      }
    };
    field.setSize(size);
    field.setScale(scale);
    return field;
  }

  private static Connection stubConnection(List<String> executedSql,
      AtomicReference<int[]> capturedPkCols) {
    Statement stmt = (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
        new Class<?>[] {Statement.class}, (proxy, method, args) -> {
          if ("execute".equals(method.getName())) {
            executedSql.add((String) args[0]);
            return true;
          }
          return null;
        });
    PreparedStatement pstmt =
        (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
            new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> null);
    return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
        new Class<?>[] {Connection.class}, (proxy, method, args) -> {
          if ("createStatement".equals(method.getName())) {
            return stmt;
          }
          if ("prepareStatement".equals(method.getName()) && args.length == 2
              && args[1] instanceof int[] cols) {
            capturedPkCols.set(cols);
            return pstmt;
          }
          return null;
        });
  }

  private static PreparedStatement capturingPreparedStatement(List<Object> capturedParams) {
    return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
        new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
          if ("setInt".equals(method.getName()) || "setString".equals(method.getName())) {
            capturedParams.add(args[1]);
          }
          return null;
        });
  }

  @Test
  void testSeparator() {
    StringBuilder sb = new StringBuilder();
    Separator sep = new Separator(" AND ", " WHERE ");
    sep.next(sb);
    sb.append("a=1");
    sep.next(sb);
    sb.append("b=2");
    assertEquals(" WHERE a=1 AND b=2", sb.toString());

    StringBuilder sb2 = new StringBuilder();
    Separator comma = new Separator();
    comma.next(sb2);
    sb2.append("x");
    comma.next(sb2);
    sb2.append("y");
    assertEquals("x,y", sb2.toString());

    StringBuilder sb3 = new StringBuilder();
    Separator pipe = new Separator("|");
    pipe.next(sb3);
    sb3.append("1");
    pipe.next(sb3);
    sb3.append("2");
    assertEquals("1|2", sb3.toString());
  }

  @Test
  void testGetLiteralAndNextValue() {
    assertEquals("null", CommandScheme.getLiteral(null));
    assertEquals("'hello'", CommandScheme.getLiteral("hello"));
    assertEquals("'2026-01-02'", CommandScheme.getLiteral(LocalDate.of(2026, 1, 2)));
    assertEquals("42", CommandScheme.getLiteral(42));

    StringBuilder sql = new StringBuilder("SELECT * FROM T WHERE a=? AND b=? AND c=?");
    CommandScheme.nextValue(sql, "foo");
    CommandScheme.nextValue(sql, 10);
    CommandScheme.nextValue(sql, null);
    assertEquals("SELECT * FROM T WHERE a='foo' AND b=10 AND c=null", sql.toString());

    // null StringBuilder is safely ignored
    CommandScheme.nextValue(null, "ignored");
  }

  @Test
  void testBaseCommandSchemeDefaultsAndHelpers() throws Exception {
    CommandScheme cs = new CommandScheme();
    assertTrue(cs.isConstraintsEnabled());
    assertTrue(cs.isIndexForFkNeeded());
    assertTrue(cs.supportsUUID());
    assertNull(cs.getLogger());

    Consumer<String> logger = s -> {};
    assertEquals(cs, cs.logger(logger));
    assertEquals(logger, cs.getLogger());
    assertFalse(cs.constraintsEnabled(false).isConstraintsEnabled());
    assertFalse(cs.indexForFkNeeded(false).isIndexForFkNeeded());

    assertEquals(" GENERATED ALWAYS AS IDENTITY", cs.getGeneratedClause());
    assertEquals("VARCHAR(50)", cs.typeName(JDBCType.VARCHAR, String.class, 50, 0));
    assertEquals("DECIMAL(10,2)", cs.typeName(JDBCType.DECIMAL, String.class, 10, 2));
    assertEquals("INTEGER", cs.typeName(JDBCType.INTEGER, Integer.class, 0, 0));
    assertEquals("TIMESTAMP WITH TIME ZONE",
        cs.typeName(JDBCType.TIMESTAMP_WITH_TIMEZONE, Object.class, 0, 0));
    assertEquals("CHAR(36)", cs.typeName(JDBCType.CHAR, UUID.class, 0, 0));

    assertEquals(JDBCType.VARCHAR, cs.getJDBCType(SampleEnum.class));
    assertEquals("TWO_LONGER".length(), cs.getSize(fieldOfType(SampleEnum.class, 0, 0)));
    assertEquals(3, cs.getScale(fieldOfType(String.class, 10, 3)));
    assertThrows(SQLException.class, () -> cs.getJDBCType(Object.class));

    // Incrementers (int/Integer/long/Long preserve boxed types)
    assertEquals(2, cs.getIncrementer(int.class).apply(1));
    assertEquals(2, cs.getIncrementer(Integer.class).apply(1));
    assertEquals(2L, cs.getIncrementer(long.class).apply(1L));
    assertEquals(2L, cs.getIncrementer(Long.class).apply(1L));
    assertNotNull(cs.getIncrementer(short.class));
    assertNotNull(cs.getIncrementer(Short.class));
    assertNotNull(cs.getIncrementer(byte.class));
    assertNotNull(cs.getIncrementer(Byte.class));

    // Enum getter & setter
    List<Object> params = new ArrayList<>();
    cs.getStmtSetter(SampleEnum.class).set(capturingPreparedStatement(params), 1, SampleEnum.ONE);
    assertEquals(List.of("ONE"), params);

    ResultSet rs = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
        new Class<?>[] {ResultSet.class}, (proxy, method, args) -> {
          if ("getString".equals(method.getName())) {
            return "TWO_LONGER";
          }
          if ("wasNull".equals(method.getName())) {
            return false;
          }
          return null;
        });
    assertEquals(SampleEnum.TWO_LONGER, cs.getRsGetter(SampleEnum.class).get(rs, 1));

    ResultSet nullRs = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
        new Class<?>[] {ResultSet.class}, (proxy, method, args) -> {
          if ("wasNull".equals(method.getName())) {
            return true;
          }
          return null;
        });
    assertNull(cs.getRsGetter(SampleEnum.class).get(nullRs, 1));

    // Paging order for default dialect: LIMIT ? OFFSET ?
    StringBuilder pageSql = new StringBuilder("SELECT 1");
    cs.addSelectPage(pageSql);
    assertEquals("SELECT 1 LIMIT ? OFFSET ?", pageSql.toString());
    List<Object> pageParams = new ArrayList<>();
    int nextIdx = cs.setSelectPageValues(capturingPreparedStatement(pageParams), pageSql, 20, 40, 1);
    assertEquals(3, nextIdx);
    assertEquals(List.of(20, 40), pageParams);
    assertEquals("SELECT 1 LIMIT 20 OFFSET 40", pageSql.toString());
  }

  @Test
  void testMsSqlServerCommandsDialect() throws Exception {
    List<String> logged = new ArrayList<>();
    List<String> executed = new ArrayList<>();
    MsSqlServerCommands cs = (MsSqlServerCommands) new MsSqlServerCommands().logger(logged::add);

    assertEquals(JDBCType.TIMESTAMP_WITH_TIMEZONE, cs.getJDBCType(-155));
    assertEquals(JDBCType.INTEGER, cs.getJDBCType(JDBCType.INTEGER.getVendorTypeNumber()));
    assertEquals("REAL", cs.typeName(JDBCType.DOUBLE, double.class, 0, 0));
    assertEquals("BIT", cs.typeName(JDBCType.BOOLEAN, boolean.class, 0, 0));
    assertEquals("DATETIMEOFFSET",
        cs.typeName(JDBCType.TIMESTAMP_WITH_TIMEZONE, Object.class, 0, 0));
    assertEquals("DATETIME2", cs.typeName(JDBCType.TIMESTAMP, Object.class, 0, 0));
    assertEquals("TEXT", cs.typeName(JDBCType.CLOB, Object.class, 0, 0));
    assertEquals("IMAGE", cs.typeName(JDBCType.BLOB, Object.class, 0, 0));
    assertEquals(" IDENTITY(1,1)", cs.getGeneratedClause());
    assertEquals(4000, cs.getSize(fieldOfType(String.class, 0, 0)));
    assertEquals(4000, cs.getSize(fieldOfType(byte[].class, 0, 0)));
    assertEquals(128, cs.getSize(fieldOfType(String.class, 128, 0)));

    StringBuilder pageSql = new StringBuilder("SELECT 1 ORDER BY 1");
    cs.addSelectPage(pageSql);
    assertEquals("SELECT 1 ORDER BY 1 OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", pageSql.toString());
    List<Object> params = new ArrayList<>();
    cs.setSelectPageValues(capturingPreparedStatement(params), pageSql, 10, 30, 1);
    assertEquals(List.of(30, 10), params);

    DbClass entity = new DbClass(cs, SampleEntity.class);
    cs.dropIndex(stubConnection(executed, new AtomicReference<>()), entity, "idx_test");
    assertEquals(List.of("DROP INDEX idx_test ON SampleEntity"), executed);
    assertEquals(List.of("DROP INDEX idx_test ON SampleEntity"), logged);
  }

  @Test
  void testMySqlCommandsDialect() throws Exception {
    List<String> logged = new ArrayList<>();
    List<String> executed = new ArrayList<>();
    MySqlCommands cs = (MySqlCommands) new MySqlCommands().logger(logged::add);

    assertEquals("TIMESTAMP", cs.typeName(JDBCType.TIMESTAMP_WITH_TIMEZONE, Object.class, 0, 0));
    assertEquals("DECIMAL(10,2)", cs.typeName(JDBCType.DECIMAL, Object.class, 0, 0));
    assertEquals("DECIMAL(12,4)", cs.typeName(JDBCType.DECIMAL, Object.class, 12, 4));
    assertEquals("TEXT", cs.typeName(JDBCType.CLOB, Object.class, 0, 0));
    assertEquals("CHAR(36)", cs.typeName(JDBCType.CHAR, UUID.class, 0, 0));
    assertEquals(" AUTO_INCREMENT", cs.getGeneratedClause());
    assertEquals(4000, cs.getSize(fieldOfType(String.class, 0, 0)));
    assertEquals(4000, cs.getSize(fieldOfType(byte[].class, 0, 0)));
    assertEquals(50, cs.getSize(fieldOfType(String.class, 50, 0)));

    DbClass entity = new DbClass(cs, SampleEntity.class);
    cs.dropIndex(stubConnection(executed, new AtomicReference<>()), entity, "idx_test");
    assertEquals(List.of("DROP INDEX idx_test ON SampleEntity"), executed);
    assertEquals(List.of("DROP INDEX idx_test ON SampleEntity"), logged);
  }

  @Test
  void testOracleCommandsDialect() throws Exception {
    OracleCommands cs = new OracleCommands();

    assertEquals("VARCHAR2(4000)", cs.typeName(JDBCType.VARCHAR, String.class, 4000, 0));
    assertEquals("BINARY_DOUBLE", cs.typeName(JDBCType.DOUBLE, double.class, 0, 0));
    assertEquals("INTEGER", cs.typeName(JDBCType.BIGINT, long.class, 0, 0));
    assertEquals("LONG RAW", cs.typeName(JDBCType.VARBINARY, byte[].class, 0, 0));
    assertEquals("TIMESTAMP", cs.typeName(JDBCType.TIME, Object.class, 0, 0));
    assertEquals("TIMESTAMP", cs.typeName(JDBCType.DATE, Object.class, 0, 0));
    assertEquals("SMALLINT", cs.typeName(JDBCType.BOOLEAN, boolean.class, 0, 0));
    assertEquals(JDBCType.DOUBLE, cs.getJDBCType(101));
    assertEquals(JDBCType.TIMESTAMP, cs.getJDBCType(-101));
    assertEquals(4000, cs.getSize(fieldOfType(String.class, 0, 0)));
    assertEquals(20, cs.getSize(fieldOfType(String.class, 20, 0)));

    StringBuilder pageSql = new StringBuilder("SELECT 1");
    cs.addSelectPage(pageSql);
    assertEquals("SELECT 1 OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", pageSql.toString());
    List<Object> params = new ArrayList<>();
    cs.setSelectPageValues(capturingPreparedStatement(params), pageSql, 5, 15, 1);
    assertEquals(List.of(15, 5), params);

    AtomicReference<int[]> capturedCols = new AtomicReference<>();
    DbClass entity = new DbClass(cs, SampleEntity.class);
    assertNotNull(cs.prepareInsertStatement(stubConnection(new ArrayList<>(), capturedCols),
        entity, "INSERT INTO SampleEntity VALUES (?)"));
    assertEquals(1, capturedCols.get().length);
    assertEquals(1, capturedCols.get()[0]);
  }

  @Test
  void testPostgresqlAndSqliteCommandsDialects() {
    PostgresqlCommands pg = new PostgresqlCommands();
    assertEquals("DOUBLE PRECISION", pg.typeName(JDBCType.DOUBLE, double.class, 0, 0));
    assertEquals("BYTEA", pg.typeName(JDBCType.VARBINARY, byte[].class, 0, 0));
    assertEquals("BYTEA", pg.typeName(JDBCType.BLOB, Object.class, 0, 0));
    assertEquals("TEXT", pg.typeName(JDBCType.CLOB, Object.class, 0, 0));
    assertEquals("UUID", pg.typeName(JDBCType.CHAR, UUID.class, 0, 0));

    SqliteCommands sqlite = new SqliteCommands();
    assertFalse(sqlite.isConstraintsEnabled());
    assertEquals(sqlite, sqlite.constraintsEnabled());
    assertEquals("", sqlite.getGeneratedClause());
    assertEquals("INTEGER", sqlite.typeName(JDBCType.BIGINT, long.class, 0, 0));
  }

  @Test
  void testInvalidRelationOppositeThrows() throws Exception {
    CommandScheme cs = new CommandScheme();
    Database.registerDbClass(cs, com.palisand.bones.persist.test.TestModel.Tag.class);
    DbClass bad = Database.registerDbClass(cs,
        com.palisand.bones.persist.test.TestModel.BadRelationSource.class);
    SQLException ex = assertThrows(SQLException.class, () -> bad.getForeignKey("tag").getOpposite());
    assertTrue(ex.getMessage().contains("doesNotExist"));
  }

  @Test
  void testStaleObjectExceptionConstructors() {
    StaleObjectException def = new StaleObjectException();
    assertEquals("Object has changed since last retrieved from database", def.getMessage());

    StaleObjectException custom = new StaleObjectException("custom stale message");
    assertEquals("custom stale message", custom.getMessage());
  }

  public static class SampleEntity {
    @Database.Id(generated = true)
    private long id;

    public long getId() {
      return id;
    }

    public void setId(long id) {
      this.id = id;
    }
  }

}
