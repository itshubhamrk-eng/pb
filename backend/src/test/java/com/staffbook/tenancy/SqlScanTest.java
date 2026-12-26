package com.staffbook.tenancy;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Design 6.1: the build fails on an unsafe statement even when no test runs it. The sources are read with the Java
 * compiler's own parser. Checked: the argument of every sql(...) call, which must be made of literals and constants so
 * that it can be read here at all, and every other string that begins like SQL.
 */
class SqlScanTest {
  private static final Path ROOT = Path.of("src/main/java/com/staffbook");
  /** identity and tenancy hold the platform's own tables; Audit also records platform events. ArchitectureTest keeps
      raw database access to these (and the command line tool, which has no SQL of its own). */
  private static final List<Path> OUTSIDE = List.of(ROOT.resolve("identity"), ROOT.resolve("tenancy"), ROOT.resolve("common/Audit.java"));
  private static final Pattern LOOKS_LIKE_SQL = Pattern.compile("^\\s*(SELECT|INSERT|UPDATE|DELETE|WITH)\\b");

  private record Result(int statements, List<String> problems) {}

  @Test
  void everyStatementPassesTheGuard() throws Exception {
    List<Path> sources;
    try (var files = Files.walk(ROOT)) {
      sources = files.filter(f -> f.toString().endsWith(".java") && OUTSIDE.stream().noneMatch(f::startsWith)).toList();
    }
    var result = scan(sources);
    assertEquals(List.of(), result.problems());
    assertTrue(result.statements() >= 60, "the scan found the statements: " + result.statements());
    System.out.println("SqlScanTest: " + result.statements() + " statements");
  }

  @Test
  void theScanSeesWhatItShould(@TempDir Path dir) throws Exception {
    var file = dir.resolve("Sample.java");
    Files.writeString(file, """
        class Sample {
          static final String BASE = "SELECT name FROM staff ";
          static final String UNUSED = "DELETE FROM shift WHERE id = :id";
          void run(Db db, String table) {
            db.sql(BASE + "WHERE tenant_id = :tenant"); // good
            db.sql(BASE + "WHERE id = :id");
            db.sql(\"""
                UPDATE branch SET name = :name
                WHERE id = :id\""");
            db.sql("SELECT * FROM " + table + " WHERE tenant_id = :tenant");
            db.sql(table);
            db.sql("SELECT %s".formatted(table));
            // db.sql("DELETE FROM holiday") is a comment
          }
        }
        """);
    var problems = String.join("\n", scan(List.of(file)).problems());
    for (String expected : new String[] {"DELETE FROM shift", "WHERE id = :id", "UPDATE branch", "cannot be read: \"SELECT * FROM \" + table",
        "cannot be read: table", "cannot be read: \"SELECT %s\".formatted(table)"})
      assertTrue(problems.contains(expected), expected + " in\n" + problems);
    // Seven: the six above and BASE where it is defined. A constant has to be safe by itself, on the strict side.
    assertEquals(7, scan(List.of(file)).problems().size(), problems);
    assertFalse(problems.contains("holiday"), problems);
  }

  private static Result scan(List<Path> sources) throws Exception {
    var compiler = ToolProvider.getSystemJavaCompiler();
    try (var files = compiler.getStandardFileManager(null, null, null)) {
      var task = (JavacTask) compiler.getTask(null, files, null, List.of(), null, files.getJavaFileObjectsFromPaths(sources));
      var units = new ArrayList<CompilationUnitTree>();
      task.parse().forEach(units::add);
      assertEquals(sources.size(), units.size());
      int statements = 0;
      var problems = new ArrayList<String>();
      for (var unit : units) {
        var constants = constants(unit);
        var found = new ArrayList<String>();
        var unreadable = new LinkedHashSet<String>();
        unit.accept(new TreeScanner<Void, Void>() {
          @Override
          public Void visitMethodInvocation(MethodInvocationTree call, Void v) {
            if (call.getMethodSelect() instanceof MemberSelectTree method && method.getIdentifier().contentEquals("sql")
                && call.getArguments().size() == 1) {
              var argument = call.getArguments().get(0);
              String sql = value(argument, constants);
              if (sql == null) unreadable.add(argument.toString());
              else if (!LOOKS_LIKE_SQL.matcher(sql).find()) found.add(sql); // the others are picked up as strings
              scan(method, v);
              // Its strings are still looked at, so that a statement inside an unreadable argument is checked too.
              return scan(argument, v);
            }
            return super.visitMethodInvocation(call, v);
          }

          @Override
          public Void visitBinary(BinaryTree tree, Void v) {
            String sql = value(tree, constants);
            if (sql == null) return super.visitBinary(tree, v);
            if (LOOKS_LIKE_SQL.matcher(sql).find()) found.add(sql);
            return null; // its parts are not statements of their own
          }

          @Override
          public Void visitLiteral(LiteralTree tree, Void v) {
            if (tree.getValue() instanceof String sql && LOOKS_LIKE_SQL.matcher(sql).find()) found.add(sql);
            return null;
          }
        }, null);
        String file = Path.of(unit.getSourceFile().toUri()).getFileName().toString();
        for (String argument : unreadable) problems.add(file + ": sql(...) argument cannot be read: " + argument);
        for (String sql : found) {
          // The front of a statement that is completed by something unknown is reported above, not judged by itself.
          if (unreadable.stream().anyMatch(u -> u.contains("\"" + sql + "\""))) continue;
          statements++;
          try {
            SqlGuard.check(sql);
          } catch (IllegalArgumentException e) {
            problems.add(file + ": " + e.getMessage());
          }
        }
      }
      return new Result(statements, problems);
    }
  }

  /** The String constants of one file, by name. A constant may be built from those above it. */
  private static Map<String, String> constants(CompilationUnitTree unit) {
    var constants = new HashMap<String, String>();
    unit.accept(new TreeScanner<Void, Void>() {
      @Override
      public Void visitVariable(VariableTree variable, Void v) {
        var flags = variable.getModifiers().getFlags();
        if (flags.contains(javax.lang.model.element.Modifier.FINAL) && flags.contains(javax.lang.model.element.Modifier.STATIC)
            && variable.getInitializer() != null) {
          String value = value(variable.getInitializer(), constants);
          if (value != null) constants.put(variable.getName().toString(), value);
        }
        return super.visitVariable(variable, v);
      }
    }, null);
    return constants;
  }

  /** The text of an expression made of literals, constants of this file and +; null for anything else. */
  private static String value(ExpressionTree tree, Map<String, String> constants) {
    return switch (tree) {
      case LiteralTree literal -> String.valueOf(literal.getValue());
      case IdentifierTree name -> constants.get(name.getName().toString());
      case ParenthesizedTree inner -> value(inner.getExpression(), constants);
      case BinaryTree sum when sum.getKind() == Tree.Kind.PLUS -> {
        String left = value(sum.getLeftOperand(), constants), right = value(sum.getRightOperand(), constants);
        yield left == null || right == null ? null : left + right;
      }
      default -> null;
    };
  }
}
