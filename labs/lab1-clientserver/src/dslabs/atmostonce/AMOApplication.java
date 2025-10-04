package dslabs.atmostonce;

import dslabs.framework.Application;
import dslabs.framework.Command;
import dslabs.framework.Result;
import java.util.HashMap;
import java.util.Map;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.ToString;

@EqualsAndHashCode
@ToString
@RequiredArgsConstructor
public final class AMOApplication<T extends Application> implements Application {
  @Getter @NonNull private final T application;

  private final Map<String, AMOResult> amoTable = new HashMap<>();

  @Override
  public AMOResult execute(Command command) {
    if (!(command instanceof AMOCommand)) {
      throw new IllegalArgumentException();
    }

    AMOCommand amoCommand = (AMOCommand) command;

    // Your code here...
    AMOResult prevResult = this.amoTable.get(amoCommand.clientId());
    if (prevResult != null) {
      if (amoCommand.sequenceNum() < prevResult.sequenceNum()) {
        return new AMOResult(null, amoCommand.sequenceNum());
      }
      if (amoCommand.sequenceNum() == prevResult.sequenceNum()) {
        return prevResult;
      }
    }

    Result newResult = this.application.execute(amoCommand.command());
    AMOResult wrappedNewResult = new AMOResult(newResult, amoCommand.sequenceNum());
    this.amoTable.put(amoCommand.clientId(), wrappedNewResult);
    return wrappedNewResult;
  }

  public Result executeReadOnly(Command command) {
    if (!command.readOnly()) {
      throw new IllegalArgumentException();
    }

    if (command instanceof AMOCommand) {
      return execute(command);
    }

    return application.execute(command);
  }

  public boolean alreadyExecuted(AMOCommand amoCommand) {
    // Your code here...
    AMOResult prevResult = this.amoTable.get(amoCommand.clientId());
    if (prevResult != null) {
      if (amoCommand.sequenceNum() <= prevResult.sequenceNum()) {
        return true;
      }
    }
    return false;
  }
}
