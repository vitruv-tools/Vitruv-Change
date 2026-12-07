package tools.vitruv.change.testutils.printing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import org.hamcrest.StringDescription;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ModelPrinterChangeTest {
  private static final List<Class<?>> PRINT_ORDER = new ArrayList<>();

  private final ExtensionContext context = mock(ExtensionContext.class);
  private final ExtensionContext.Store store = mock(ExtensionContext.Store.class);
  private final ModelPrinterChange extension = new ModelPrinterChange();
  private ModelPrinter originalPrinter;
  private AutoCloseable restorePrinter;
  private AutoCloseable scopeChange;

  @BeforeEach
  void setUp() {
    originalPrinter = ModelPrinting.getPrinter();
    restorePrinter = ModelPrinting.use(Function.identity());
    PRINT_ORDER.clear();
    when(context.getStore(any(ExtensionContext.Namespace.class))).thenReturn(store);
    doAnswer(invocation -> {
      scopeChange = invocation.getArgument(1);
      return null;
    }).when(store).put(eq(ModelPrinter.class), any(AutoCloseable.class));
  }

  @AfterEach
  void restorePrinting() throws Exception {
    try {
      if (scopeChange != null) {
        scopeChange.close();
      }
    } finally {
      restorePrinter.close();
    }
  }

  @Test
  void missingAnnotationsLeaveThePrinterUnchanged() throws Exception {
    when(context.getTestClass()).thenReturn(Optional.of(UnannotatedSettings.class));
    when(context.getTestMethod()).thenReturn(
        Optional.of(UnannotatedSettings.class.getDeclaredMethod("settings")));

    extension.beforeAll(context);
    extension.beforeEach(context);

    assertSame(originalPrinter, ModelPrinting.getPrinter());
    verifyNoInteractions(store);
  }

  @Test
  void classAnnotationPreservesPrinterOrderFallbackAndScopeCleanup() throws Exception {
    String fallbackOutput = renderValue();

    installClass(OrderedSettings.class);

    assertEquals(fallbackOutput, renderValue());
    assertEquals(List.of(FirstPrinter.class, SecondPrinter.class), PRINT_ORDER);
    assertScopeCleanup();
  }

  @Test
  void methodAnnotationPreservesPrinterOrderAndScopeCleanup() throws Exception {
    String fallbackOutput = renderValue();
    when(context.getTestMethod()).thenReturn(
        Optional.of(OrderedSettings.class.getDeclaredMethod("settings")));

    extension.beforeEach(context);

    assertEquals(fallbackOutput, renderValue());
    assertEquals(List.of(SecondPrinter.class, FirstPrinter.class), PRINT_ORDER);
    assertScopeCleanup();
  }

  @Test
  void firstResponsiblePrinterHandlesTheValue() {
    installClass(ResponsibleSettings.class);
    DefaultPrintTarget target = new DefaultPrintTarget();

    PrintResult result = ModelPrinting.getPrinter().printObject(
        target, new DefaultPrintIdProvider(), "value");

    assertEquals(PrintResult.PRINTED, result);
    assertEquals("custom", target.toString());
    assertEquals(List.of(FirstPrinter.class, AcceptingPrinter.class), PRINT_ORDER);
  }

  @Test
  void missingZeroArgumentConstructorRetainsItsError() {
    IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
        () -> installClass(MissingConstructorSettings.class));

    assertEquals(NoDefaultConstructorPrinter.class + " has no zero-arg constructor!",
        exception.getMessage());
    assertSame(originalPrinter, ModelPrinting.getPrinter());
    verifyNoInteractions(store);
  }

  @ParameterizedTest
  @MethodSource("constructorFailures")
  void constructorFailuresRetainTheirExceptionWrapping(
      Class<?> settingsClass, Class<? extends Throwable> expectedCause) {
    RuntimeException exception = assertThrows(RuntimeException.class,
        () -> installClass(settingsClass));

    assertEquals(RuntimeException.class, exception.getClass());
    if (expectedCause == InstantiationException.class) {
      assertInstanceOf(expectedCause, exception.getCause());
    } else {
      InvocationTargetException invocation =
          assertInstanceOf(InvocationTargetException.class, exception.getCause());
      assertInstanceOf(expectedCause, invocation.getCause());
      assertEquals("constructor failed", invocation.getCause().getMessage());
    }
    assertSame(originalPrinter, ModelPrinting.getPrinter());
    verifyNoInteractions(store);
  }

  private void installClass(Class<?> settingsClass) {
    when(context.getTestClass()).thenReturn(Optional.of(settingsClass));
    extension.beforeAll(context);
  }

  private void assertScopeCleanup() throws Exception {
    assertNotNull(scopeChange);
    scopeChange.close();
    assertSame(originalPrinter, ModelPrinting.getPrinter());
  }

  private static String renderValue() {
    StringDescription description = new StringDescription();
    ModelPrinting.appendModelValue(description, "value");
    return description.toString();
  }

  private static Stream<Arguments> constructorFailures() {
    return Stream.of(
        Arguments.of(RuntimeFailureSettings.class, IllegalArgumentException.class),
        Arguments.of(CheckedFailureSettings.class, Exception.class),
        Arguments.of(ErrorFailureSettings.class, AssertionError.class),
        Arguments.of(AbstractSettings.class, InstantiationException.class));
  }

  private static class UnannotatedSettings {
    void settings() {}
  }

  @UseModelPrinter({FirstPrinter.class, SecondPrinter.class})
  private static class OrderedSettings {
    @UseModelPrinter({SecondPrinter.class, FirstPrinter.class})
    void settings() {}
  }

  @UseModelPrinter({FirstPrinter.class, AcceptingPrinter.class, SecondPrinter.class})
  private static class ResponsibleSettings {}

  @UseModelPrinter(NoDefaultConstructorPrinter.class)
  private static class MissingConstructorSettings {}

  @UseModelPrinter(RuntimeFailurePrinter.class)
  private static class RuntimeFailureSettings {}

  @UseModelPrinter(CheckedFailurePrinter.class)
  private static class CheckedFailureSettings {}

  @UseModelPrinter(ErrorFailurePrinter.class)
  private static class ErrorFailureSettings {}

  @UseModelPrinter(AbstractPrinter.class)
  private static class AbstractSettings {}

  private abstract static class RecordingPrinter implements ModelPrinter {
    @Override
    public ModelPrinter withSubPrinter(ModelPrinter subPrinter) {
      return this;
    }

    @Override
    public PrintResult printObject(PrintTarget target, PrintIdProvider idProvider, Object object) {
      PRINT_ORDER.add(getClass());
      return PrintResult.NOT_RESPONSIBLE;
    }
  }

  /** First declining printer used to verify annotation order. */
  public static class FirstPrinter extends RecordingPrinter {}

  /** Second declining printer used to verify annotation order. */
  public static class SecondPrinter extends RecordingPrinter {}

  /** Printer that handles a value before later printers are consulted. */
  public static class AcceptingPrinter extends RecordingPrinter {
    @Override
    public PrintResult printObject(PrintTarget target, PrintIdProvider idProvider, Object object) {
      PRINT_ORDER.add(getClass());
      return target.print("custom");
    }
  }

  /** Printer without a public zero-argument constructor. */
  public static class NoDefaultConstructorPrinter extends RecordingPrinter {
    /** Creates the fixture using a constructor that requires an argument. */
    public NoDefaultConstructorPrinter(String ignored) {}
  }

  /** Printer whose constructor fails with a runtime exception. */
  public static class RuntimeFailurePrinter extends RecordingPrinter {
    /** Throws the fixture's constructor failure. */
    public RuntimeFailurePrinter() {
      throw new IllegalArgumentException("constructor failed");
    }
  }

  /** Printer whose constructor fails with a checked exception. */
  public static class CheckedFailurePrinter extends RecordingPrinter {
    /** Throws the fixture's constructor failure. */
    public CheckedFailurePrinter() throws Exception {
      throw new Exception("constructor failed");
    }
  }

  /** Printer whose constructor fails with an error. */
  public static class ErrorFailurePrinter extends RecordingPrinter {
    /** Throws the fixture's constructor failure. */
    public ErrorFailurePrinter() {
      throw new AssertionError("constructor failed");
    }
  }

  /** Printer that cannot be instantiated because its class is abstract. */
  public abstract static class AbstractPrinter extends RecordingPrinter {}
}
