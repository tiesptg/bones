package com.palisand.bones.persist;

import java.sql.JDBCType;
import java.util.UUID;
import com.palisand.bones.persist.Database.RsGetter;
import com.palisand.bones.persist.Database.StmtSetter;

/**
 * The CommandScheme for the PostgreSQL database
 */
public class PostgresqlCommands extends CommandScheme {

  @Override
  RsGetter getRsGetter(Class<?> cls) {
    if (cls == UUID.class) {
      return (rs, pos) -> rs.getObject(pos, UUID.class);
    }
    return super.getRsGetter(cls);
  }

  @Override
  StmtSetter getStmtSetter(Class<?> cls) {
    if (cls == UUID.class) {
      return (rs, pos, value) -> rs.setObject(pos, value);
    }
    return super.getStmtSetter(cls);
  }

  @Override
  String typeName(JDBCType type, Class<?> cls, int size, int scale) {
    if (type == JDBCType.DOUBLE) {
      return "DOUBLE PRECISION";
    } else if (type == JDBCType.VARBINARY || type == JDBCType.BLOB) {
      return "BYTEA";
    } else if (type == JDBCType.CLOB) {
      return "TEXT";
    } else if (cls == UUID.class) {
      return "UUID";
    }
    return super.typeName(type, cls, size, scale);
  }

}
