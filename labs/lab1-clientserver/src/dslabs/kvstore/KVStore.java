package dslabs.kvstore;

import java.util.HashMap;
import java.util.Map;

import dslabs.framework.Application;
import dslabs.framework.Command;
import dslabs.framework.Result;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NonNull;
import lombok.ToString;

@ToString
@EqualsAndHashCode
public class KVStore implements Application {

  public interface KVStoreCommand extends Command {}

  public interface SingleKeyCommand extends KVStoreCommand {
    String key();
  }

  @Data
  public static final class Get implements SingleKeyCommand {
    @NonNull private final String key;

    @Override
    public boolean readOnly() {
      return true;
    }
  }

  @Data
  public static final class Put implements SingleKeyCommand {
    @NonNull private final String key, value;
  }

  @Data
  public static final class Append implements SingleKeyCommand {
    @NonNull private final String key, value;
  }

  public interface KVStoreResult extends Result {}

  @Data
  public static final class GetResult implements KVStoreResult {
    @NonNull private final String value;
  }

  @Data
  public static final class KeyNotFound implements KVStoreResult {}

  @Data
  public static final class PutOk implements KVStoreResult {}

  @Data
  public static final class AppendResult implements KVStoreResult {
    @NonNull private final String value;
  }

  // Your code here...
  private final Map<String, String> data = new HashMap<>();

  @Override
  public KVStoreResult execute(Command command) {
    if (command instanceof Get) {
      Get g = (Get) command;
      // Your code here...
      String value = this.data.get(g.key());
      if (value != null) {
        return new GetResult(value);
      }
      return new KeyNotFound();
    }

    if (command instanceof Put) {
      Put p = (Put) command;
      // Your code here...
      this.data.put(p.key, p.value());
      return new PutOk();
    }

    if (command instanceof Append) {
      Append a = (Append) command;
      // Your code here...
      String value = this.data.get(a.key);
      if (value != null) {
        String newValue = value + a.value();
        this.data.put(a.key(), newValue);
        return new AppendResult(newValue);
      }
      this.data.put(a.key(), a.value());
      return new AppendResult(a.value());
    }

    throw new IllegalArgumentException();
  }
}
