package io.flashfix.tagvalue;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.flashfix.testkit.HotPathRules;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

  private static final JavaClasses CODEC =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("io.flashfix.tagvalue");

  @Test
  void hotPathClassesFollowTheZeroGcRules() {
    HotPathRules.checkAll(CODEC);
  }
}
