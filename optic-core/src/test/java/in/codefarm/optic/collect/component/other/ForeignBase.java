package in.codefarm.optic.collect.component.other;

/** Has a package-private method that a proxy in another package can't override. */
public class ForeignBase {

    String hidden() {
        return "hidden";
    }
}
