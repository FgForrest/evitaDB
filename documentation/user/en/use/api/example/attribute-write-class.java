import lombok.AccessLevel;
import lombok.Setter;

@EntityRef("Product")
@Data
public class MyEntityEditor {

	// contains attribute `name` if fetched and not null
	@Attribute(name = "name", localized = true)
	@Setter(AccessLevel.NONE)
	@Nullable private String name;

	// contains attribute `name` if fetched and not null
	@AttributeRef("name")
	@Setter(AccessLevel.NONE)
	@Nullable private String nameAgain;

	// contains attribute `markets` or null if not fetched or not set
	@AttributeRef("markets")
	@Nullable private String[] markets;

	// contains attribute `markets` or empty collection if not fetched or not set (it never contains null value)
	@AttributeRef("markets")
	@Nonnull private Collection<String> marketsAsCollection;

	// contains attribute `markets` or empty list if not fetched or not set (it never contains null value)
	@AttributeRef("markets")
	@Nonnull private List<String> marketsAsList;

	// contains attribute `markets` or empty set if not fetched or not set (it never contains null value)
	@AttributeRef("markets")
	@Nonnull private Set<String> marketsAsSet;

	// sets localized attribute `name` in the specified locale
	@AttributeRef("name")
	public void setName(@Nullable String value, @Nonnull Locale locale) {
	}

	// sets localized attribute `name` using explicit pairing
	@AttributeRef("name")
	public void setNameAgain(@Nullable String value, @Nonnull Locale locale) {
	}

}
