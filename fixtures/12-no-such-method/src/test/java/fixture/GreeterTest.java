package fixture;

import fixture.greeter.Greeter;
import org.junit.Assert;
import org.junit.Test;

public class GreeterTest {

    @Test
    public void greets() {
        Assert.assertEquals("HALLO WELT!", Greeter.greet("Welt"));
    }
}
