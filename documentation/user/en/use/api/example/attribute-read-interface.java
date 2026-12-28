@EntityRef("Product")
public interface MyEntity {

	// returns attribute `name` for the single fetched locale, or null if unavailable
	@Attribute(name = "name", localized = true)
	@Nullable String getName();

	// returns attribute `name` in requested locale
	// the entity must be fetched in this locale or multiple locales including the requested one
	@AttributeRef("name")
	@Nullable String getName(@Nonnull Locale locale);

	// returns attribute `name` for the single fetched locale, or null if unavailable
	@AttributeRef("name")
	@Nullable String getNameAgain();

	// returns attribute `name`, or throws when the attribute or its locale was not fetched
	@AttributeRef("name")
	@Nullable String getNameOrThrow() throws ContextMissingException;

	// returns an optional name, or throws when the attribute or its locale was not fetched
	@AttributeRef("name")
	@Nonnull Optional<String> getNameIfPresent() throws ContextMissingException;

	// returns attribute `markets` or null if not fetched or not set
	@AttributeRef("markets")
	@Nullable String[] getMarkets();

	// returns attribute `markets` in requested locale
	// the entity must be fetched in this locale or multiple locales including the requested one
	@AttributeRef("markets")
	@Nullable String[] getMarkets(@Nonnull Locale locale);

	// returns attribute `markets` as a collection, empty if not fetched or not set
	@AttributeRef("markets")
	@Nonnull Collection<String> getMarketsAsCollection();

	// returns attribute `markets` as a list, empty if not fetched or not set
	@AttributeRef("markets")
	@Nonnull List<String> getMarketsAsList();

	// returns attribute `markets` as a set, empty if not fetched or not set
	@AttributeRef("markets")
	@Nonnull Set<String> getMarketsAsSet();

	// returns attribute `markets` as collection (or you can use list/set/array variants)
	// or empty optional if attribute is not set, throws exception when attribute is not fetched
	@AttributeRef("markets")
	@Nonnull Optional<Collection<String>> getMarketsAsCollectionIfPresent() throws ContextMissingException;

}
