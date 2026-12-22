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
package org.sonar.plugins.php;

import com.sonar.sslr.api.RecognitionException;
import java.io.File;
import java.io.InterruptedIOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.DurationStatistics;
import org.sonar.api.batch.fs.InputFile;
import org.sonar.api.batch.fs.TextRange;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.batch.sensor.cpd.NewCpdTokens;
import org.sonar.api.batch.sensor.highlighting.NewHighlighting;
import org.sonar.api.batch.sensor.issue.NewIssue;
import org.sonar.api.batch.sensor.issue.NewIssueLocation;
import org.sonar.api.batch.sensor.symbol.NewSymbolTable;
import org.sonar.api.issue.NoSonarFilter;
import org.sonar.api.measures.CoreMetrics;
import org.sonar.api.measures.FileLinesContextFactory;
import org.sonar.api.rule.RuleKey;
import org.sonar.php.PHPAnalyzer;
import org.sonar.php.cache.Cache;
import org.sonar.php.checks.ParsingErrorCheck;
import org.sonar.php.checks.UncatchableExceptionCheck;
import org.sonar.php.checks.utils.PhpUnitCheck;
import org.sonar.php.checks.utils.TestFileExcludedCheck;
import org.sonar.php.compat.PhpFileImpl;
import org.sonar.php.filters.SuppressWarningFilter;
import org.sonar.php.highlighter.SymbolHighlighter;
import org.sonar.php.highlighter.SyntaxHighlighterVisitor;
import org.sonar.php.metrics.CpdVisitor;
import org.sonar.php.metrics.FileMeasures;
import org.sonar.php.symbols.ProjectSymbolData;
import org.sonar.php.utils.Throwables;
import org.sonar.plugins.php.api.cache.CacheContext;
import org.sonar.plugins.php.api.visitors.FileIssue;
import org.sonar.plugins.php.api.visitors.IssueLocation;
import org.sonar.plugins.php.api.visitors.LineIssue;
import org.sonar.plugins.php.api.visitors.PHPCheck;
import org.sonar.plugins.php.api.visitors.PhpFile;
import org.sonar.plugins.php.api.visitors.PhpInputFileContext;
import org.sonar.plugins.php.api.visitors.PhpIssue;
import org.sonar.plugins.php.api.visitors.PreciseIssue;
import org.sonarsource.analyzer.commons.appsec.TestFileClassifier;

class AnalysisScanner extends Scanner {

  private static final Logger LOG = LoggerFactory.getLogger(AnalysisScanner.class);
  private final PHPChecks checks;
  private final FileLinesContextFactory fileLinesContextFactory;
  private final NoSonarFilter noSonarFilter;
  private final RuleKey parsingErrorRuleKey;

  private final boolean hasTestFileChecks;

  private final CacheContext cacheContext;
  private final PHPAnalyzer phpAnalyzer;
  private final SuppressWarningFilter suppressWarningFilter = new SuppressWarningFilter();
  private final TestFileClassifier testFileClassifier;
  private int numScannedWithoutParsing = 0;

  public AnalysisScanner(SensorContext context,
    PHPChecks checks,
    FileLinesContextFactory fileLinesContextFactory,
    NoSonarFilter noSonarFilter,
    ProjectSymbolData projectSymbolData,
    DurationStatistics statistics,
    CacheContext cacheContext) {
    super(context, statistics, new Cache(cacheContext));
    this.checks = checks;
    this.fileLinesContextFactory = fileLinesContextFactory;
    this.noSonarFilter = noSonarFilter;
    this.parsingErrorRuleKey = getParsingErrorRuleKey();
    this.cacheContext = cacheContext;
    this.testFileClassifier = TestFileClassifier.of(context.config(), "**/test/**", "**/tests/**", "**/Tests/**", "**/spec/**");

    List<PHPCheck> mainFileChecks = getMainFileChecks();
    List<PHPCheck> testFileChecks = getTestFileChecks();
    hasTestFileChecks = !testFileChecks.isEmpty();

    File workingDir = context.fileSystem().workDir();
    var frameworkDetectionEnabled = "true".equalsIgnoreCase(context.config().get(PhpPlugin.PHP_FRAMEWORK_DETECTION).orElse(""));
    phpAnalyzer = new PHPAnalyzer(mainFileChecks, testFileChecks, workingDir, projectSymbolData, statistics, cacheContext, suppressWarningFilter, frameworkDetectionEnabled);
  }

  @Override
  void execute(List<InputFile> files) {
    super.execute(files);
    reportStatistics(numScannedWithoutParsing, files.size());
  }

  private static void reportStatistics(int numSkippedFiles, int numTotalFiles) {
    LOG.info("The PHP analyzer was able to leverage cached data from previous analyses for {} out of {} files. These files were not parsed.",
      numSkippedFiles, numTotalFiles);
  }

  /**
   * These checks will be applied on main files
   */
  private List<PHPCheck> getMainFileChecks() {
    List<PHPCheck> applicableChecks = this.checks.all();
    if (inSonarLint(context)) {
      applicableChecks = applicableChecks.stream()
        .filter(e -> !(e instanceof UncatchableExceptionCheck))
        .toList();
    }
    return applicableChecks;
  }

  /**
   * These checks will be applied on test files
   */
  private List<PHPCheck> getTestFileChecks() {
    return this.checks.all().stream()
      .filter(PhpUnitCheck.class::isInstance)
      .toList();
  }

  private boolean scanFileWithoutParsing(InputFile inputFile, CpdVisitor cpdVisitor) {
    PhpFile pythonFile = PhpFileImpl.create(inputFile);
    PhpInputFileContext inputFileContext = new PhpInputFileContext(pythonFile, context.fileSystem().workDir(), cacheContext);
    for (PHPCheck check : checks.all()) {
      if (!check.scanWithoutParsing(inputFileContext)) {
        return false;
      }
    }
    return cpdVisitor.scanWithoutParsing(inputFileContext);
  }

  @Override
  String name() {
    return "PHP rules";
  }

  @Override
  void scanFile(InputFile inputFile) {
    CpdVisitor cpdVisitor = new CpdVisitor();

    if (fileCanBeSkipped(inputFile) && scanFileWithoutParsing(inputFile, cpdVisitor)) {
      saveCpdData(inputFile, cpdVisitor.getCpdTokens());
      numScannedWithoutParsing++;
      return;
    }

    try {
      phpAnalyzer.nextFile(inputFile);
    } catch (RecognitionException e) {
      checkInterrupted(e);
      LOG.warn("Unable to parse file [{}] at line {}", inputFile.uri(), e.getLine());
      LOG.warn(e.getMessage());
      saveParsingIssue(context, e, inputFile);
      return;
    }

    computeMeasuresAndSaveCpdData(inputFile, cpdVisitor);

    noSonarFilter.noSonarInFile(inputFile, phpAnalyzer.computeNoSonarLines());
    List<PhpIssue> issues = inputFile.type() == InputFile.Type.MAIN ? phpAnalyzer.analyze() : phpAnalyzer.analyzeTest();
    issues = filterTestFileExcludedIssues(inputFile, issues);
    issues = filterIssuesByWarningSuppressor(inputFile, issues);
    saveIssues(context, issues, inputFile);
  }

  private void computeMeasuresAndSaveCpdData(InputFile inputFile, CpdVisitor cpdVisitor) {
    if (!inSonarLint(context)) {
      saveSyntaxHighlighting(inputFile);
      saveSymbolHighlighting(inputFile);

      if (inputFile.type() == InputFile.Type.MAIN) {
        saveNewFileMeasures(context,
          phpAnalyzer.computeMeasures(fileLinesContextFactory.createFor(inputFile)),
          inputFile);
        PhpFile phpFile = PhpFileImpl.create(inputFile);
        List<CpdVisitor.CpdToken> cpdTokens = cpdVisitor.computeCpdTokens(phpFile, phpAnalyzer.currentFileTree(), phpAnalyzer.currentFileSymbolTable(), cacheContext);
        saveCpdData(inputFile, cpdTokens);
      }
    }
  }

  private void saveSyntaxHighlighting(InputFile inputFile) {
    NewHighlighting highlighting = context.newHighlighting().onFile(inputFile);
    SyntaxHighlighterVisitor.highlight(phpAnalyzer.currentFileTree(), highlighting);
    highlighting.save();
  }

  private void saveSymbolHighlighting(InputFile inputFile) {
    NewSymbolTable symbolTable = context.newSymbolTable().onFile(inputFile);
    SymbolHighlighter.highlight(phpAnalyzer.currentFileSymbolTable(), symbolTable);
    symbolTable.save();
  }

  private void saveCpdData(InputFile inputFile, List<CpdVisitor.CpdToken> cpdTokens) {
    NewCpdTokens newCpdTokens = context.newCpdTokens().onFile(inputFile);
    cpdTokens.forEach(cpdToken -> newCpdTokens.addToken(
      cpdToken.line(),
      cpdToken.column(),
      cpdToken.endLine(),
      cpdToken.endColumn(),
      cpdToken.text()));

    newCpdTokens.save();
  }

  @Override
  protected boolean fileCanBeSkipped(InputFile file) {
    return super.fileCanBeSkipped(file) || (file.type() == InputFile.Type.TEST && !hasTestFileChecks);
  }

  private List<PhpIssue> filterTestFileExcludedIssues(InputFile inputFile, List<PhpIssue> issues) {
    if (testFileClassifier.looksLikeTestFile(inputFile)) {
      return issues.stream()
        .filter(issue -> !(issue.check() instanceof TestFileExcludedCheck))
        .toList();
    }
    return issues;
  }

  private List<PhpIssue> filterIssuesByWarningSuppressor(InputFile inputFile, List<PhpIssue> issues) {
    return issues.stream()
      .filter(issue -> isIncluded(inputFile, issue))
      .toList();
  }

  private boolean isIncluded(InputFile inputFile, PhpIssue issue) {
    RuleKey ruleKey = checks.ruleKeyFor(issue.check());
    if (ruleKey != null) {
      if (issue instanceof LineIssue lineIssue) {
        return suppressWarningFilter.accept(inputFile.uri().toString(), ruleKey.toString(), lineIssue.line());
      } else if (issue instanceof PreciseIssue preciseIssue) {
        return suppressWarningFilter.accept(inputFile.uri().toString(), ruleKey.toString(), preciseIssue.primaryLocation().startLine());
      }
    }
    return true;
  }

  private void saveIssues(SensorContext context, List<PhpIssue> issues, InputFile inputFile) {
    for (PhpIssue issue : issues) {
      RuleKey ruleKey = checks.ruleKeyFor(issue.check());
      NewIssue newIssue = context.newIssue()
        .forRule(ruleKey)
        .gap(issue.cost());

      switch (issue) {
        case LineIssue lineIssue -> {
          NewIssueLocation location = newIssue.newLocation()
            .message(lineIssue.message())
            .on(inputFile)
            .at(inputFile.selectLine(lineIssue.line()));

          newIssue.at(location);
        }
        case FileIssue fileIssue -> {
          NewIssueLocation location = newIssue.newLocation()
            .message(fileIssue.message())
            .on(inputFile);

          newIssue.at(location);
        }
        default -> {
          PreciseIssue preciseIssue = (PreciseIssue) issue;

          newIssue.at(newLocation(inputFile, newIssue, preciseIssue.primaryLocation()));
          preciseIssue.secondaryLocations().forEach(secondary -> addSecondaryLocation(context, inputFile, newIssue, secondary));
        }
      }

      newIssue.save();
    }
  }

  /**
   * Creates and saves an issue for a parsing error.
   */
  private void saveParsingIssue(SensorContext context, RecognitionException e, InputFile inputFile) {
    if (parsingErrorRuleKey != null) {
      NewIssue issue = context.newIssue();

      NewIssueLocation location = issue.newLocation()
        .message("A parsing error occurred in this file.")
        .on(inputFile)
        .at(inputFile.selectLine(e.getLine()));

      issue
        .forRule(parsingErrorRuleKey)
        .at(location)
        .save();
    }

    context.newAnalysisError()
      .onFile(inputFile)
      .at(inputFile.newPointer(e.getLine(), 0))
      .message(e.getMessage())
      .save();
  }

  @Override
  void logException(Exception e, InputFile file) {
    LOG.warn("Could not analyse {}", file, e);
  }

  @Override
  void onEnd() {
    phpAnalyzer.terminate();
  }

  private static void saveNewFileMeasures(SensorContext context, FileMeasures fileMeasures, InputFile inputFile) {
    context.<Integer>newMeasure().on(inputFile).withValue(fileMeasures.getLinesOfCodeNumber()).forMetric(CoreMetrics.NCLOC).save();
    context.<Integer>newMeasure().on(inputFile).withValue(fileMeasures.getCommentLinesNumber()).forMetric(CoreMetrics.COMMENT_LINES).save();
    context.<Integer>newMeasure().on(inputFile).withValue(fileMeasures.getClassNumber()).forMetric(CoreMetrics.CLASSES).save();
    context.<Integer>newMeasure().on(inputFile).withValue(fileMeasures.getFunctionNumber()).forMetric(CoreMetrics.FUNCTIONS).save();
    context.<Integer>newMeasure().on(inputFile).withValue(fileMeasures.getStatementNumber()).forMetric(CoreMetrics.STATEMENTS).save();
    context.<Integer>newMeasure().on(inputFile).withValue(fileMeasures.getFileCognitiveComplexity()).forMetric(CoreMetrics.COGNITIVE_COMPLEXITY).save();
    context.<Integer>newMeasure().on(inputFile).withValue(fileMeasures.getFileComplexity()).forMetric(CoreMetrics.COMPLEXITY).save();
  }

  private static void addSecondaryLocation(SensorContext context, InputFile inputFile, NewIssue newIssue, IssueLocation secondary) {
    InputFile file = inputFile;
    String filePath = secondary.filePath();
    if (filePath != null) {
      file = context.fileSystem().inputFile(context.fileSystem().predicates().is(new File(filePath)));
    }
    if (file != null) {
      newIssue.addLocation(newLocation(file, newIssue, secondary));
    }
  }

  private static NewIssueLocation newLocation(InputFile inputFile, NewIssue issue, IssueLocation location) {
    TextRange range = inputFile.newRange(location.startLine(), location.startLineOffset(), location.endLine(), location.endLineOffset());

    NewIssueLocation newLocation = issue.newLocation()
      .on(inputFile)
      .at(range);

    if (location.message() != null) {
      newLocation.message(location.message());
    }
    return newLocation;
  }

  private static void checkInterrupted(Exception e) {
    Throwable cause = Throwables.getRootCause(e);
    if (cause instanceof InterruptedException || cause instanceof InterruptedIOException) {
      throw new AnalysisException("Analysis cancelled", e);
    }
  }

  private RuleKey getParsingErrorRuleKey() {
    List<RuleKey> keys = checks.all().stream()
      .filter(ParsingErrorCheck.class::isInstance)
      .map(checks::ruleKeyFor)
      .toList();

    return keys.isEmpty() ? null : keys.get(0);
  }
}
