package io.liquidsoftware.impossible.jackson

import arrow.core.toNonEmptyListOrNull
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonIncludeProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonUnwrapped
import com.fasterxml.jackson.annotation.OptBoolean
import io.liquidsoftware.impossible.DecodingError.InvalidValue.Companion.MAX_ERRORS
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Invalid
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.WireError
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.exc.InputCoercionException
import tools.jackson.databind.BeanDescription
import tools.jackson.databind.BeanProperty
import tools.jackson.databind.DatabindException
import tools.jackson.databind.DeserializationConfig
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JavaType
import tools.jackson.databind.JsonNode
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.deser.NullValueProvider
import tools.jackson.databind.deser.SettableBeanProperty
import tools.jackson.databind.deser.ValueDeserializerModifier
import tools.jackson.databind.deser.bean.BeanDeserializerBase
import tools.jackson.databind.deser.std.DelegatingDeserializer
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.databind.node.TreeTraversingParser
import tools.jackson.databind.type.ArrayType
import tools.jackson.databind.type.CollectionLikeType
import tools.jackson.databind.type.CollectionType
import tools.jackson.databind.type.MapLikeType
import tools.jackson.databind.type.MapType
import java.util.Collections
import java.util.WeakHashMap

// Jackson stops at the first failure. This file reads a document that a mapper has already
// rejected, only to find every failure in it. No value it reads is ever returned to a caller.
//
// It uses a copy of the mapper in which objects, lists and maps check their parts one at a
// time: the real deserializer reads an object that has only one of its fields, or a list with
// only one of its elements. So every setting, annotation and module of the mapper applies.
// The whole value is read only when no part of it failed.
//
// A document may be made to cost as much as it can. So each object, list and map stops at the
// number of failures that are reported, and values nested deeper than MAX_DEPTH are read whole.

/** Every failure of [document] as a [type], or null if this reading finds none. */
internal fun JsonMapper.errorsIn(document: JsonNode, type: JavaType): Invalid? = try {
    val _ = checking().treeToValue<Any?>(document, type)
    null
} catch (failure: DatabindException) {
    failure.inputErrors(deserializationConfig())
} catch (failure: InputCoercionException) {
    failure.inputErrors(deserializationConfig())
}

/** Objects, lists and maps inside each other that are checked one by one. Each takes a few kilobytes of the stack. */
private const val MAX_DEPTH = 64

private val checkingMappers = Collections.synchronizedMap(WeakHashMap<JsonMapper, JsonMapper>())

private fun JsonMapper.checking(): JsonMapper = checkingMappers.computeIfAbsent(this) {
    it.rebuild().enable(DeserializationFeature.WRAP_EXCEPTIONS).addModule(
        SimpleModule("impossible-checking").setDeserializerModifier(CheckParts),
    ).build()
}

private object CheckParts : ValueDeserializerModifier() {
    override fun modifyDeserializer(
        config: DeserializationConfig,
        beanDescRef: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>,
    ): ValueDeserializer<*> = if (deserializer is BeanDeserializerBase) {
        CheckedObject(deserializer, DeclaredFields(config, beanDescRef.get()))
    } else {
        deserializer
    }

    override fun modifyArrayDeserializer(
        config: DeserializationConfig,
        valueType: ArrayType,
        beanDescRef: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>,
    ): ValueDeserializer<*> = CheckedList(deserializer)

    override fun modifyCollectionDeserializer(
        config: DeserializationConfig,
        type: CollectionType,
        beanDescRef: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>,
    ): ValueDeserializer<*> = CheckedList(deserializer)

    override fun modifyCollectionLikeDeserializer(
        config: DeserializationConfig,
        type: CollectionLikeType,
        beanDescRef: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>,
    ): ValueDeserializer<*> = CheckedList(deserializer)

    override fun modifyMapDeserializer(
        config: DeserializationConfig,
        type: MapType,
        beanDescRef: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>,
    ): ValueDeserializer<*> = CheckedMap(deserializer)

    override fun modifyMapLikeDeserializer(
        config: DeserializationConfig,
        type: MapLikeType,
        beanDescRef: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>,
    ): ValueDeserializer<*> = CheckedMap(deserializer)
}

/** Reads with [delegate], after it has checked each part of the value on its own. */
private abstract class Checked(private val delegate: ValueDeserializer<*>) : DelegatingDeserializer(delegate) {
    /** The failures of the parts of [value], or null if it has no parts that can be read on their own. */
    protected abstract fun partErrors(value: JsonNode, ctxt: DeserializationContext): Sequence<FieldError<ValidationError>>?

    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Any? {
        val outer = ctxt.getAttribute(Parts) as Parts?
        if (outer != null && outer.depth >= MAX_DEPTH) return super.deserialize(p, ctxt)
        if (outer != null && outer.areGood) {
            val value = outer.next(this) ?: return super.deserialize(p, ctxt)
            p.skipValue()
            return value
        }
        val value: JsonNode = (p as? NodeParser)?.takeValue() ?: ctxt.readTree(p)
        val parts = Parts(depth = (outer?.depth ?: 0) + 1)
        ctxt.setAttribute(Parts, parts)
        try {
            val errors = partErrors(value, ctxt)?.take(MAX_ERRORS)?.toList()
            errors?.toNonEmptyListOrNull()?.let { throw InvalidValueException(p, delegate.handledType().name, it) }
            parts.areGood = errors != null
            return read(value, ctxt).also { outer?.add(this, it) }
        } finally {
            ctxt.setAttribute(Parts, outer)
        }
    }

    private fun read(value: JsonNode, ctxt: DeserializationContext): Any? = NodeParser(value, ctxt).use { parser ->
        val _ = parser.nextToken()
        super.deserialize(parser, ctxt)
    }

    /** The failures of a value that holds only one part. */
    protected fun errorsOf(holder: JsonNode, ctxt: DeserializationContext): List<FieldError<ValidationError>> =
        try {
            val _ = read(holder, ctxt)
            emptyList()
        } catch (failure: DatabindException) {
            failure.inputErrors(ctxt.config).orEmpty()
        } catch (failure: InputCoercionException) {
            failure.inputErrors(ctxt.config).orEmpty()
        }
}

/** Moves to the end of a value, which is inside an object once Jackson has read the name of its subclass. */
private fun JsonParser.skipValue() {
    val _ = skipChildren()
    while (hasToken(JsonToken.PROPERTY_NAME)) {
        val _ = nextToken()
        val _ = skipChildren()
        val _ = nextToken()
    }
}

private class NodeParser(root: JsonNode, ctxt: DeserializationContext) : TreeTraversingParser(root, ctxt) {
    /** Moves to the end of the object or list that starts here and returns it, without the copy that reading a tree makes. */
    fun takeValue(): JsonNode? = if (_currToken?.isStructStart == true) skipChildren().run { currentNode() } else null
}

/**
 * The values inside the value that is being read. They are read one at a time to check
 * them, and then again as parts of the whole. The second time, each of them is taken from here:
 * otherwise a value would be read as often as there are values around it.
 */
private class Parts(val depth: Int) {
    private val read = ArrayDeque<Pair<Checked, Any?>>()

    /** Whether every part has been checked, so that the whole is being read. */
    var areGood = false

    fun add(reader: Checked, value: Any?) = read.addLast(reader to value)

    /** The next part, or null if it has to be read again. */
    fun next(reader: Checked): Any? {
        val part = read.removeFirstOrNull()
        if (part?.first !== reader) read.clear()
        return part?.takeIf { it.first === reader }?.second
    }

    companion object Key
}

/** What the class [description] says about its fields, for the questions that its deserializer does not answer. */
private class DeclaredFields(
    private val config: DeserializationConfig,
    private val description: BeanDescription,
    private val hasOwnRules: Boolean = false,
) {
    /** The fields that a document can set, unless the class ignores them. */
    val settable: Set<String> = description.findProperties().filter { it.couldDeserialize() }.map { it.name }.toSet()

    private val ignored = config.getDefaultPropertyIgnorals(description.beanClass, description.classInfo)
    private val included = config.getDefaultPropertyInclusions(description.beanClass, description.classInfo).included
    private val known = settable + description.ignoredPropertyNames.orEmpty() + ignored.ignored
    private val failsOnUnknown = config.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES) &&
        config.problemHandlers == null && !hasOwnRules && !ignored.ignoreUnknown && included == null

    /** Whether Jackson is sure to reject a field called [key]. */
    fun rejects(key: String): Boolean = failsOnUnknown && key !in known

    /** The same class as the type of [property], which can have rules of its own about the fields to ignore. */
    fun usedFor(property: BeanProperty): DeclaredFields {
        val rules = listOf(JsonIgnoreProperties::class.java, JsonIncludeProperties::class.java)
        val hasRules = rules.any { property.getAnnotation(it) != null }
        return if (hasRules) DeclaredFields(config, description, hasOwnRules = true) else this
    }
}

private class CheckedObject(
    private val bean: BeanDeserializerBase,
    private val declared: DeclaredFields,
) : Checked(bean) {
    override fun newDelegatingInstance(newDelegatee: ValueDeserializer<*>): ValueDeserializer<*> =
        if (newDelegatee is BeanDeserializerBase) CheckedObject(newDelegatee, declared) else newDelegatee

    override fun createContextual(ctxt: DeserializationContext, property: BeanProperty?): ValueDeserializer<*> {
        val contextual = super.createContextual(ctxt, property)
        return when {
            contextual is CheckedObject && property != null -> CheckedObject(contextual.bean, declared.usedFor(property))
            else -> contextual
        }
    }

    override fun partErrors(value: JsonNode, ctxt: DeserializationContext): Sequence<FieldError<ValidationError>>? {
        val fields = bean.properties().asSequence().toList()
        if (value !is ObjectNode || !isReadByField(fields, ctxt)) return null
        val required = bean.creatorProperties().asSequence().filter { it.isRequiredInput(ctxt) }.associateBy { it.name }
        val written = value.properties().groupBy { (key, _) -> fields.indexOfFirst { it.isWrittenAs(key, ctxt) } }
        val declaredErrors = fields.withIndex().asSequence().flatMap { (index, field) ->
            val parts = written[index]
            when {
                parts != null -> parts.flatMap { (key, part) -> errorsOf(key, part, field, required[field.name], ctxt) }
                field.name in required && !field.hasValueWhenAbsent(ctxt) -> listOf(missing(field.name))
                else -> emptyList()
            }
        }
        val otherErrors = written[-1].orEmpty().asSequence().flatMap { (key, part) ->
            if (!bean.hasAnySetter() && declared.rejects(key)) {
                listOf(FieldError(FieldPath.of(key), WireError.UnknownField))
            } else {
                errorsOf(key, part, key, ctxt)
            }
        }
        return declaredErrors + otherErrors
    }

    private fun errorsOf(
        key: String,
        part: JsonNode,
        field: SettableBeanProperty,
        required: SettableBeanProperty?,
        ctxt: DeserializationContext,
    ): List<FieldError<ValidationError>> =
        if (part.isNull && required?.acceptsNull(ctxt) == false) listOf(missing(key)) else errorsOf(key, part, field.name, ctxt)

    private fun missing(key: String): FieldError<ValidationError> = FieldError(FieldPath.of(key), RequiredError.Missing)

    /**
     * Whether each field can be read without the others. That is not so for a type that is
     * written as another one, for an object with an id, and for a class with a field that its
     * deserializer keeps apart: one that is unwrapped, or whose type is named by another field.
     */
    private fun isReadByField(fields: List<SettableBeanProperty>, ctxt: DeserializationContext): Boolean =
        !bean.valueInstantiator.canCreateUsingDelegate() && bean.getObjectIdReader(ctxt) == null &&
            fields.map { it.name }.containsAll(declared.settable)

    private fun errorsOf(
        key: String,
        part: JsonNode,
        name: String,
        ctxt: DeserializationContext,
    ): List<FieldError<ValidationError>> {
        val place = FieldPath.of(key)
        val holder = ctxt.nodeFactory.objectNode().apply { val _ = set(key, part) }
        // Reading one field on its own also fails for the required fields that it leaves out.
        // It can fail for one of those before it finds that a field with a default value is
        // null: that failure is found only when all other fields are good.
        val own = errorsOf(holder, ctxt).filter {
            (it.path.segments.firstOrNull() as? FieldPath.Segment.Name)?.name in setOf(name, key)
        }
        return own.map { FieldError(it.path.movedTo(place), if (part.isNull) RequiredError.Missing else it.error) }
    }

    private fun SettableBeanProperty.isWrittenAs(key: String, ctxt: DeserializationContext): Boolean {
        val ignoreCase = ctxt.isEnabled(MapperFeature.ACCEPT_CASE_INSENSITIVE_PROPERTIES)
        return name.equals(key, ignoreCase) || findAliases(ctxt.config).any { it.simpleName.equals(key, ignoreCase) }
    }

    private fun SettableBeanProperty.isRequiredInput(ctxt: DeserializationContext): Boolean =
        (isRequired || ctxt.isEnabled(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)) &&
            !isInjectionOnly && getAnnotation(JsonUnwrapped::class.java) == null

    /** An annotation can ask for a field that may be null. Otherwise, only a type that excludes null makes a field required. */
    private fun SettableBeanProperty.acceptsNull(ctxt: DeserializationContext): Boolean {
        val annotation = getAnnotation(JsonProperty::class.java)
        val isAskedFor = annotation != null && (annotation.required || annotation.isRequired == OptBoolean.TRUE)
        val mayBeNull = (isAskedFor || !isRequired) && !ctxt.isEnabled(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
        return mayBeNull || hasValue { getNullValue(ctxt) }
    }

    /** Some types have a value for a field that is not there, such as an empty `Optional`. */
    private fun SettableBeanProperty.hasValueWhenAbsent(ctxt: DeserializationContext): Boolean = hasValue {
        getAbsentValue(ctxt)
    }

    private fun SettableBeanProperty.hasValue(find: NullValueProvider.() -> Any?): Boolean = try {
        nullValueProvider?.find() != null
    } catch (_: DatabindException) {
        // The provider is set to reject null.
        false
    }
}

private class CheckedList(delegate: ValueDeserializer<*>) : Checked(delegate) {
    override fun newDelegatingInstance(newDelegatee: ValueDeserializer<*>): ValueDeserializer<*> = CheckedList(newDelegatee)

    override fun partErrors(value: JsonNode, ctxt: DeserializationContext): Sequence<FieldError<ValidationError>>? {
        if (value !is ArrayNode) return null
        return value.values().asSequence().withIndex().flatMap { (index, part) ->
            val holder = ctxt.nodeFactory.arrayNode(1).apply { val _ = add(part) }
            errorsOf(holder, ctxt).map { FieldError(it.path.movedTo(FieldPath.ROOT.index(index)), it.error) }
        }
    }
}

private class CheckedMap(delegate: ValueDeserializer<*>) : Checked(delegate) {
    override fun newDelegatingInstance(newDelegatee: ValueDeserializer<*>): ValueDeserializer<*> = CheckedMap(newDelegatee)

    override fun partErrors(value: JsonNode, ctxt: DeserializationContext): Sequence<FieldError<ValidationError>>? {
        if (value !is ObjectNode) return null
        return value.properties().asSequence().flatMap { (key, part) ->
            val holder = ctxt.nodeFactory.objectNode().apply { val _ = set(key, part) }
            errorsOf(holder, ctxt).map { FieldError(it.path.movedTo(FieldPath.of(key)), it.error) }
        }
    }
}

/** This path with its first step, the only part of a holder, replaced by [place]. */
private fun FieldPath.movedTo(place: FieldPath): FieldPath = segments.drop(1).fold(place) { path, step ->
    when (step) {
        is FieldPath.Segment.Name -> path.child(step.name)
        is FieldPath.Segment.Index -> path.index(step.index)
    }
}
