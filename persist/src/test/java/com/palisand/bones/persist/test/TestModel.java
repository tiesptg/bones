package com.palisand.bones.persist.test;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import com.palisand.bones.persist.Database.Db;
import com.palisand.bones.persist.Database.DontPersist;
import com.palisand.bones.persist.Database.Id;
import com.palisand.bones.persist.Database.Index;
import com.palisand.bones.persist.Database.Mapped;
import com.palisand.bones.persist.Database.Relation;
import com.palisand.bones.persist.Table;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

public class TestModel {

  public enum Status {
    ACTIVE, INACTIVE, ARCHIVED
  }

  @Data
  @Db(name = "CustomItem")
  public static class Item {
    @Id(generated = true)
    private long id;
    @Index(value = "code", unique = true)
    @Index("code_name")
    @Db(name = "itemCode", size = 32)
    private String code;
    @Index("code_name")
    @Db(size = 100)
    private String name;
    private Status status;
    private boolean enabled;
    private Boolean featured;
    private short priority;
    private int quantity;
    private Integer optionalCount;
    @Db(size = 12, scale = 3)
    private BigDecimal price;
    private double weight;
    private LocalDate releaseDate;
    private LocalDateTime updatedAt;
    private OffsetDateTime createdAt;
    private Time openTime;
    private Date legacyDate;
    private byte[] payload;
    private UUID externalId;
    @DontPersist
    private String transientNote;
  }

  @Data
  public static class Tag {
    @Id
    @Db(size = 40)
    private String code;
    @Db(size = 100)
    private String label;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Department extends Table {
    @Index("dept_name")
    @Db(size = 80)
    private String name;
    private List<Employee> employees;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Employee extends Table {
    @Db(size = 80)
    private String name;
    private int salary;
    @Relation(opposite = "employees")
    private Department department;
    private Employee manager;
    private List<Employee> reports;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Badge extends Table {
    @Db(size = 20)
    private String number;
    @Index(value = "emp_badge", unique = true)
    private Employee employee;
  }

  @Data
  public static class SkillAssignment {
    @Id
    private Employee employee;
    @Id
    private Tag tag;
    private int level;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Animal extends Table {
    @Db(size = 60)
    private String name;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  @Mapped
  public static class MappedPet extends Animal {
    @Db(size = 60)
    private String nickname;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Dog extends MappedPet {
    @Db(size = 60)
    private String breed;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Cat extends MappedPet {
    private boolean indoor;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Bird extends Animal {
    private int wingspan;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Owner extends Table {
    @Db(size = 80)
    private String name;
    private Animal pet;
  }

  // Schema evolution models (mapped to same table name via @Db)
  public static class EvoV1 {
    @Data
    @Db(name = "EvoParent")
    public static class ParentV1 {
      @Id(generated = true)
      private long id;
      @Db(size = 50)
      private String title;
    }

    @Data
    @Db(name = "EvoChild")
    public static class ChildV1 {
      @Id(generated = true)
      private long id;
      @Index("old_idx")
      @Db(size = 50)
      private String oldColumn;
      private ParentV1 parent;
    }
  }

  public static class EvoV2 {
    @Data
    @Db(name = "EvoChild")
    public static class ChildV2 {
      @Id(generated = true)
      private long id;
      @Index("new_idx")
      @Db(size = 80)
      private String newColumn;
    }
  }

  // Negative-case model
  @Data
  public static class BadRelationSource {
    @Id(generated = true)
    private long id;
    @Relation(opposite = "doesNotExist")
    private Tag tag;
  }

}
