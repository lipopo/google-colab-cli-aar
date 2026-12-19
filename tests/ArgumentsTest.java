package dev.colab.demo;
import java.util.Arrays;
public class ArgumentsTest {
    public static void main(String[] args) {
        check("colab exec -f 'a b.py'","exec","-f","a b.py");
        check("ssh -- echo \"\"","ssh","--","echo","");
        check("upload a\\ b","upload","a b");
        check("","--help");
        try { Arguments.parse("exec 'a"); throw new AssertionError(); }
        catch(IllegalArgumentException expected) {}
    }
    static void check(String text,String...expected) {
        if(!Arrays.equals(Arguments.parse(text),expected))throw new AssertionError(text);
    }
}
