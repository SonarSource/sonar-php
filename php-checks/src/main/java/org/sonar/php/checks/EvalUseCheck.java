/*
 * SonarQube PHP Plugin
 * Copyright (C) 2010-2026 SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the Sonar Source-Available License for more details.
 *
 * You should have received a copy of the Sonar Source-Available License
 * along with this program; if not, see https://sonarsource.com/license/ssal/
 */
package org.sonar.php.checks;

import java.util.Set;
import org.sonar.check.Rule;
import org.sonar.php.api.PHPKeyword;
import org.sonar.php.checks.utils.FunctionUsageCheck;
import org.sonar.plugins.php.api.tree.expression.BinaryExpressionTree;
import org.sonar.plugins.php.api.tree.expression.ExpressionTree;
import org.sonar.plugins.php.api.tree.expression.FunctionCallTree;
import org.sonar.plugins.php.api.tree.expression.HeredocStringLiteralTree;
import org.sonar.plugins.php.api.tree.expression.ParenthesisedExpressionTree;

@Rule(key = EvalUseCheck.KEY)
public class EvalUseCheck extends FunctionUsageCheck {

  public static final String KEY = "S1523";
  private static final String MESSAGE = "Make sure that this dynamic injection or execution of code is safe.";

  @Override
  protected Set<String> lookedUpFunctionNames() {
    return Set.of(PHPKeyword.EVAL.getValue());
  }

  @Override
  protected void checkFunctionCall(FunctionCallTree tree) {
    if (!isConstantString(tree.callArguments().get(0).value())) {
      context().newIssue(this, tree.callee(), MESSAGE);
    }
  }

  private static boolean isConstantString(ExpressionTree tree) {
    return switch (tree.getKind()) {
      // double-quoted strings with interpolation are EXPANDABLE_STRING_LITERAL, not REGULAR_STRING_LITERAL
      case REGULAR_STRING_LITERAL, NOWDOC_LITERAL -> true;
      case HEREDOC_LITERAL -> ((HeredocStringLiteralTree) tree).expressions().isEmpty();
      case PARENTHESISED_EXPRESSION -> isConstantString(((ParenthesisedExpressionTree) tree).expression());
      case CONCATENATION -> isConstantString(((BinaryExpressionTree) tree).leftOperand())
        && isConstantString(((BinaryExpressionTree) tree).rightOperand());
      default -> false;
    };
  }

}
