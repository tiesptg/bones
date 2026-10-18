package com.palisand.bones.persist;

import java.sql.JDBCType;

public class SqliteCommands extends CommandScheme {

  public SqliteCommands() {
    super.constraintsEnabled(false);
  }

  public CommandScheme constraintsEnabled() {
    return this;
  }

  @Override
  String getGeneratedClause() {
    return "";
  }

  @Override
  String typeName(JDBCType type, Class<?> cls, int size, int scale) {
    if (type == JDBCType.BIGINT) {
      return "INTEGER";
    }
    return super.typeName(type, cls, size, scale);
  }



}
