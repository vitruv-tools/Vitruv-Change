package tools.vitruv.change.interaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.Console;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import tools.vitruv.change.interaction.UserInteractionOptions.InputValidator;
import tools.vitruv.change.interaction.UserInteractionOptions.WindowModality;

class CliInteractionResultProviderImplTest {
  private static final WindowModality MODALITY = WindowModality.MODAL;
  private static final String TITLE = "Title";
  private static final String MESSAGE = "Message";
  private static final String ACCEPT = "OK";
  private static final String CANCEL = "Cancel";
  private static final List<String> CHOICES = List.of("First", "Second");

  private final Console console = mock(Console.class);
  private final CliInteractionResultProviderImpl provider =
      new CliInteractionResultProviderImpl(console);

  @Test
  void rejectsUnavailableConsole() {
    IllegalStateException exception = assertThrows(IllegalStateException.class,
        () -> new CliInteractionResultProviderImpl(null));

    assertEquals("Console not available", exception.getMessage());
  }

  @Test
  void confirmationRejectsEndOfInput() {
    assertEndOfInput(() -> provider.getConfirmationInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, "No", CANCEL));
  }

  @Test
  void confirmationPreservesPositiveAndNegativeAnswers() {
    when(console.readLine(anyString())).thenReturn(" YES ", "y", "n");

    assertTrue(provider.getConfirmationInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, "No", CANCEL));
    assertTrue(provider.getConfirmationInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, "No", CANCEL));
    assertFalse(provider.getConfirmationInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, "No", CANCEL));
  }

  @Test
  void textInputRejectsEndOfInputBeforeCallingValidator() {
    InputValidator validator = mock(InputValidator.class);

    assertEndOfInput(() -> provider.getTextInputInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, validator));

    verifyNoInteractions(validator);
  }

  @Test
  void textInputRejectsEndOfInputDuringRetry() {
    InputValidator validator = mock(InputValidator.class);
    when(console.readLine(anyString())).thenReturn("invalid", (String) null);

    assertEndOfInput(() -> provider.getTextInputInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, validator));
  }

  @Test
  void textInputAcceptsValidAnswerAfterRetry() {
    InputValidator validator = mock(InputValidator.class);
    when(validator.isInputValid("valid")).thenReturn(true);
    when(console.readLine(anyString())).thenReturn("invalid", "valid");

    assertEquals("valid", provider.getTextInputInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, validator));
  }

  @Test
  void textInputPreservesCancellation() {
    when(console.readLine(anyString())).thenReturn(CANCEL);

    assertEquals(CANCEL, provider.getTextInputInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, mock(InputValidator.class)));
  }

  @Test
  void singleSelectionRejectsEndOfInput() {
    assertEndOfInput(() -> provider.getMultipleChoiceSingleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, CHOICES));
  }

  @Test
  void singleSelectionRejectsEndOfInputAfterInvalidNumber() {
    when(console.readLine(anyString())).thenReturn("invalid", (String) null);

    assertEndOfInput(() -> provider.getMultipleChoiceSingleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, CHOICES));
  }

  @Test
  void singleSelectionRejectsEndOfInputAfterOutOfRangeNumber() {
    when(console.readLine(anyString())).thenReturn("2", (String) null);

    assertEndOfInput(() -> provider.getMultipleChoiceSingleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, CHOICES));
  }

  @Test
  void singleSelectionAcceptsValidAnswerAfterRetry() {
    when(console.readLine(anyString())).thenReturn("invalid", "1");

    assertEquals(1, provider.getMultipleChoiceSingleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, CHOICES));
  }

  @Test
  void singleSelectionPreservesCancellation() {
    when(console.readLine(anyString())).thenReturn(CANCEL);

    assertEquals(0, provider.getMultipleChoiceSingleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, CHOICES));
  }

  @Test
  void multipleSelectionRejectsEndOfInput() {
    // Empty choices reach the input read without the separate nonempty-choice iterator defect.
    assertEndOfInput(() -> provider.getMultipleChoiceMultipleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, List.of()));
  }

  @Test
  void multipleSelectionRejectsEndOfInputDuringRetry() {
    when(console.readLine(anyString())).thenReturn("invalid", (String) null);

    assertEndOfInput(() -> provider.getMultipleChoiceMultipleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, List.of()));
  }

  @Test
  void multipleSelectionPreservesCancellation() {
    when(console.readLine(anyString())).thenReturn(CANCEL);

    assertIterableEquals(List.of(0), provider.getMultipleChoiceMultipleSelectionInteractionResult(
        MODALITY, TITLE, MESSAGE, ACCEPT, CANCEL, List.of()));
  }

  private static void assertEndOfInput(Executable request) {
    IllegalStateException exception = assertThrows(IllegalStateException.class, request);

    assertEquals("Console input ended before an interaction result was provided",
        exception.getMessage());
  }
}
