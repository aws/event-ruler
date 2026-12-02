package software.amazon.event.ruler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class CartesianProduct {

    private CartesianProduct() { }

    static <T> List<List<T>> of(final List<? extends List<? extends T>> lists) {
        List<List<T>> product = Collections.singletonList(Collections.emptyList());
        for (final List<? extends T> list : lists) {
            final List<List<T>> longer = new ArrayList<>(product.size() * list.size());
            for (final List<T> combination : product) {
                for (final T element : list) {
                    final List<T> extended = new ArrayList<>(combination);
                    extended.add(element);
                    longer.add(extended);
                }
            }
            product = longer;
        }
        return product;
    }
}
