@file:OptIn(ExperimentalSerializationApi::class, InternalSerializationApi::class, SealedSerializationApi::class)

package io.liquidsoftware.impossible.serialization

import arrow.core.toNonEmptyListOrNull
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.DecodingError.InvalidValue.Companion.MAX_ERRORS
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Invalid
import io.liquidsoftware.impossible.Parse
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.WireError
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.MissingFieldException
import kotlinx.serialization.SealedSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.internal.AbstractPolymorphicSerializer
import kotlinx.serialization.internal.MapLikeSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.cancellation.CancellationException

// Json stops at the first failure. This file reads a document that Json has already rejected,
// only to find every failure in it. No value it reads is ever returned to a caller.
//
// A serializer cannot continue past a part that failed: there is no value to give it, and a
// null in place of one crashes native code. So an object is read again without the fields
// that failed, until the rest is known to be good. The elements of a list or a map are alike,
// so after the first failure the rest are read here, the way the serializer read the others.
//
// A document may be made to cost as much as it can. So each object, list and map stops at the
// number of failures that are reported, and values nested deeper than MAX_DEPTH are read whole.
//
// JsonDecoder is not stable for inheritance, and AbstractPolymorphicSerializer and
// MapLikeSerializer are internal API. All have kept their shape for years, and a document that
// Json accepts never gets here.

/** Every failure of [document] as the type of [deserializer], or null if this reading finds none. */
internal fun Json.errorsIn(document: JsonElement, deserializer: DeserializationStrategy<*>): Invalid? = try {
    // By default Json quotes the surrounding document in every exception, which is slow for a long list of bad values.
    val json = Json(this) { exceptionsWithDebugInfo = false }
    val _ = json.decodeFromJsonElement(Checking(deserializer), document)
    null
} catch (invalid: InvalidValueException) {
    invalid.errors
}

/** Objects, lists and maps inside each other that are checked one by one. Each takes a few kilobytes of the stack. */
private const val MAX_DEPTH = 64

/**
 * Reads what [inner] reads, and fails with an [InvalidValueException] that has every failure
 * in it. [depth] counts the values around it. [discriminator] is the key that chose [inner] as
 * a subclass, which it does not know.
 */
private class Checking<T>(
    private val inner: DeserializationStrategy<T>,
    private val depth: Int = 0,
    private val discriminator: String? = null,
) : DeserializationStrategy<T> {
    override val descriptor: SerialDescriptor get() = inner.descriptor

    @Suppress("TooGenericExceptionCaught") // A serializer written by hand may fail in any way without a field that it needs.
    override fun deserialize(decoder: Decoder): T {
        if (decoder !is JsonDecoder) return inner.deserialize(decoder)
        val element = if (decoder.decodeNotNullMark()) decoder.decodeJsonElement() else JsonNull
        val progress = Progress(inner, depth, discriminator)
        while (true) {
            try {
                return if (inner is AbstractPolymorphicSerializer<*> && !decoder.json.configuration.useArrayPolymorphism) {
                    subclass(inner, decoder, element)
                } else {
                    inner.deserialize(if (depth < MAX_DEPTH) CheckingDecoder(decoder, progress) else decoder)
                }
            } catch (failure: IllegalArgumentException) {
                failure.rethrowCancellation()
                handle(failure, element, progress)
            } catch (failure: Throwable) {
                if (failure is Error || failure is CancellationException || !progress.hasFailed) throw failure
                reject(progress.failures() ?: throw failure)
            }
        }
    }

    /** Records a [failure] of one field, so that the rest can be read, or fails for the whole value. */
    private fun handle(failure: IllegalArgumentException, element: JsonElement, progress: Progress) {
        val field = progress.reading
        if (field == null && failure is InvalidValueException) throw failure
        val errors = when {
            // A programmer error, unless the serializer needed a field that has failed.
            failure !is SerializationException && !descriptor.reportsBadText -> progress.failures() ?: throw failure
            field != null -> {
                progress.fail(field, (failure as? InvalidValueException)?.errors ?: progress.wrongForm(field))
                if (progress.canReadAgain) return
                progress.checkRest(after = field)
                progress.failures()
            }
            failure is MissingFieldException -> progress.missing(failure.missingFields)
            else -> null
        }
        reject(errors ?: descriptor.wrongForm(element))
    }

    /** Reads a sealed or open type: the subclass that the discriminator names. */
    @Suppress("UNCHECKED_CAST")
    private fun subclass(serializer: AbstractPolymorphicSerializer<*>, decoder: JsonDecoder, element: JsonElement): T {
        if (element !is JsonObject) reject(descriptor.wrongForm(element))
        val key = descriptor.annotations.filterIsInstance<JsonClassDiscriminator>().firstOrNull()?.discriminator
            ?: decoder.json.configuration.classDiscriminator
        val name = (element[key] as? JsonPrimitive)?.contentOrNull
        val subclass = serializer.findPolymorphicSerializerOrNull(decoder, name)
            ?: reject(unknownSubclass(name, element[key] ?: JsonNull).under(FieldPath.of(key)))
        // Only Json itself can tell a transforming serializer to ignore the discriminator.
        val checked = if (subclass is JsonTransformingSerializer<*>) serializer else Checking(subclass, depth, key)
        return decoder.json.decodeFromJsonElement(checked, element) as T
    }

    private fun unknownSubclass(name: String?, discriminator: JsonElement): Invalid =
        if (name != null && descriptor.kind == PolymorphicKind.SEALED) {
            // The second element of the descriptor has the names of the subclasses.
            invalidRoot(Parse.Error.UnknownOption(descriptor.getElementDescriptor(1).elementNames.toList()))
        } else {
            descriptor.wrongForm(discriminator)
        }

    private fun reject(errors: Invalid): Nothing = throw InvalidValueException(DecodingError.InvalidValue(descriptor.serialName, errors))
}

/** Hands every nested value to [Checking]. */
private class CheckingDecoder(private val decoder: JsonDecoder, private val progress: Progress) : JsonDecoder by decoder {
    override fun <T> decodeSerializableValue(deserializer: DeserializationStrategy<T>): T =
        decoder.decodeSerializableValue(progress.sameValue(deserializer))

    override fun <T : Any> decodeNullableSerializableValue(deserializer: DeserializationStrategy<T?>): T? =
        decoder.decodeNullableSerializableValue(progress.sameValue(deserializer))

    override fun decodeInline(descriptor: SerialDescriptor): Decoder {
        val inline = decoder.decodeInline(descriptor)
        return if (inline is JsonDecoder) CheckingDecoder(inline, progress) else inline
    }

    override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder {
        val structure = decoder.beginStructure(descriptor)
        if (structure !is JsonDecoder) return structure
        val layout = Layout(descriptor, structure.decodeJsonElement(), structure.json)
        // Json describes the whole object for each unknown key, which is slow for an object with many.
        val known = layout.withoutUnknownKeys?.let {
            json.decodeFromJsonElement(DecoderOf(descriptor), it).beginStructure(descriptor) as JsonDecoder
        }
        return CheckingStructure(known ?: structure, progress).also { progress.begin(layout, known ?: structure) }
    }
}

/** Gives the decoder that Json reads an element with. */
private class DecoderOf(override val descriptor: SerialDescriptor) : DeserializationStrategy<JsonDecoder> {
    override fun deserialize(decoder: Decoder): JsonDecoder = decoder as JsonDecoder
}

/** The elements of one object, list or map. */
private class CheckingStructure(private val structure: JsonDecoder, private val progress: Progress) : JsonDecoder by structure {
    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
        while (true) {
            val index = structure.decodeElementIndex(descriptor)
            if (index == CompositeDecoder.DECODE_DONE) {
                progress.finish()
                return index
            }
            if (progress.start(index)) return index
        }
    }

    override fun <T> decodeSerializableElement(
        descriptor: SerialDescriptor,
        index: Int,
        deserializer: DeserializationStrategy<T>,
        previousValue: T?,
    ): T = progress.read(index) {
        structure.decodeSerializableElement(descriptor, it, progress.partOf(deserializer), previousValue)
    }

    override fun <T : Any> decodeNullableSerializableElement(
        descriptor: SerialDescriptor,
        index: Int,
        deserializer: DeserializationStrategy<T?>,
        previousValue: T?,
    ): T? = progress.read(index) {
        structure.decodeNullableSerializableElement(descriptor, it, progress.partOf(deserializer), previousValue)
    }
}

/** What is known about one object, list or map of [serializer], kept while it is read again. */
private class Progress(
    private val serializer: DeserializationStrategy<*>,
    private val depth: Int,
    private val discriminator: String?,
) {
    private var layout: Layout? = null
    private var structure: JsonDecoder? = null

    /** How the serializer reads the elements of a list, or the keys and the values of a map. */
    private val readers = mutableMapOf<Int, (Int) -> Any?>()
    private val values = mutableMapOf<Int, Any?>()
    private val failed = mutableMapOf<Int, Invalid>()
    private val present = mutableSetOf<Int>()
    private var failures = 0

    /** The element being read. A failure now belongs to it, whoever throws it. */
    var reading: Int? = null
        private set

    /** Whether the serializer has to do without a part that failed. */
    val hasFailed: Boolean get() = failed.isNotEmpty()

    /** Whether as many failures were found as are reported. */
    private val isFull: Boolean get() = failures >= MAX_ERRORS

    /** Whether reading again, without the parts that failed, may find more. */
    val canReadAgain: Boolean get() = layout?.isUniform == false && !isFull

    /** Checks the same value with the serializer that its own serializer hands it to. */
    fun <T> sameValue(deserializer: DeserializationStrategy<T>): DeserializationStrategy<T> = Checking(deserializer, depth, discriminator)

    fun <T> partOf(deserializer: DeserializationStrategy<T>): DeserializationStrategy<T> = Checking(deserializer, depth + 1)

    fun begin(layout: Layout, structure: JsonDecoder) {
        this.layout = layout
        this.structure = structure
        reading = null
        // When the first key fails, its value was not read yet.
        if (serializer is MapLikeSerializer<*, *, *, *>) {
            readers[1] = {
                structure.decodeSerializableElement(layout.descriptor, it, partOf(serializer.valueSerializer))
            }
        }
    }

    /** Moves on to the element at [index]. False if it has failed before and is skipped. */
    fun start(index: Int): Boolean {
        present += index
        reading = index
        return index !in failed
    }

    fun fail(index: Int, errors: Invalid) {
        failed[index] = errors.under(layout!!.pathOf(index))
        failures += errors.size
        reading = null
    }

    /**
     * Reads the elements of a list or a map that come [after] the first one that failed. Json
     * never got to them, so an exception that is no failure of the input, such as a failed
     * `require` in a constructor, does not replace the failures already found.
     */
    @Suppress("TooGenericExceptionCaught")
    fun checkRest(after: Int) {
        val layout = layout!!
        if (!layout.isUniform) return
        while (!isFull) {
            val index = structure!!.decodeElementIndex(layout.descriptor)
            if (index == CompositeDecoder.DECODE_DONE) return
            val read = readers[index % layout.kinds]
            if (index <= after || read == null) continue
            try {
                val _ = read(index)
            } catch (invalid: InvalidValueException) {
                fail(index, invalid.errors)
            } catch (other: Throwable) {
                if (other is Error || other is CancellationException) throw other
            }
        }
    }

    /** Every element was visited. Once one has failed, the value cannot be constructed. */
    fun finish() {
        reading = null
        val layout = layout!!
        failures(if (!layout.isUniform) layout.required.filterNot { it in present } else emptyList())?.let {
            throw InvalidValueException(DecodingError.InvalidValue(layout.descriptor.serialName, it))
        }
    }

    /** The failures so far, with the [absent] elements, in the order the type declares its fields. */
    fun failures(absent: List<Int> = emptyList()): Invalid? {
        val unknown = layout?.unknownKeys.orEmpty() - setOfNotNull(discriminator)
        if (failed.isEmpty() && unknown.isEmpty()) return null
        return (failed + absent.associateWith { missingAt(it) }).entries.sortedBy { it.key }.flatMap { it.value }
            .plus(unknown.map { FieldError(FieldPath.of(it), WireError.UnknownField) })
            .toNonEmptyListOrNull()
    }

    fun missing(names: List<String>): Invalid? = layout?.let { layout ->
        names.map(layout.descriptor::getElementIndex).filter { it != CompositeDecoder.UNKNOWN_NAME }.flatMap(::missingAt)
            .toNonEmptyListOrNull()
    }

    /** Why the primitive at [index] could not be read: it has no serializer of its own to say so. */
    fun wrongForm(index: Int): Invalid = layout!!.let {
        if (!it.isUniform && index >= it.descriptor.elementsCount) return invalidRoot(WireError.WrongForm)
        it.descriptor.getElementDescriptor(index).wrongForm(it.valueAt(index))
    }

    private fun missingAt(index: Int): Invalid = invalidRoot(RequiredError.Missing).under(layout!!.pathOf(index))

    /** Reads the element at [index] with [read], which can also read the elements that are like it. */
    @Suppress("UNCHECKED_CAST")
    fun <T> read(index: Int, read: (Int) -> T): T {
        val layout = layout!!
        if (layout.isUniform) {
            readers[index % layout.kinds] = read
            return read(index)
        }
        if (index in values) return values[index] as T
        return read(index).also { values[index] = it }
    }
}

/** How [element] spells the elements of [descriptor]. */
private class Layout(val descriptor: SerialDescriptor, private val element: JsonElement, private val json: Json) {
    private val keys = (element as? JsonObject)?.keys?.toList().orEmpty()

    /** Whether every element is like the others, as in a list or a map. An object, or a list with a type for each place, is not. */
    val isUniform: Boolean = when (descriptor.kind) {
        StructureKind.LIST -> descriptor.elementsCount == 1
        StructureKind.MAP -> true
        else -> false
    }

    /** The keys and the values of a map are read in turn. */
    val kinds: Int = if (descriptor.kind == StructureKind.MAP) 2 else 1

    val required: List<Int> get() = (0 until descriptor.elementsCount).filterNot(descriptor::isElementOptional)

    /** The keys that make Json reject this object, none if it is set to ignore them. */
    val unknownKeys: Set<String> = if (element is JsonObject && !isUniform && !ignoresUnknownKeys()) {
        element.keys - (0 until descriptor.elementsCount).flatMap(::namesOf)
    } else {
        emptySet()
    }

    val withoutUnknownKeys: JsonObject? get() = if (unknownKeys.isEmpty()) null else JsonObject((element as JsonObject) - unknownKeys)

    fun pathOf(index: Int): FieldPath = if (element is JsonArray) FieldPath.ROOT.index(index) else FieldPath.of(keyOf(index))

    fun valueAt(index: Int): JsonElement = when (element) {
        is JsonArray -> element[index]
        is JsonObject -> element[keyOf(index)] ?: JsonNull
        is JsonPrimitive -> element
    }

    private fun keyOf(index: Int): String {
        if (descriptor.kind == StructureKind.MAP) return keys[index / 2]
        val names = namesOf(index)
        return names.firstOrNull { element is JsonObject && it in element } ?: names.first()
    }

    private fun ignoresUnknownKeys() =
        json.configuration.ignoreUnknownKeys || descriptor.annotations.any { it is JsonIgnoreUnknownKeys }

    /** The names Json accepts for an element, the usual one first. */
    private fun namesOf(index: Int): List<String> {
        val declared = descriptor.getElementName(index)
        val usual = json.configuration.namingStrategy?.serialNameForJson(descriptor, index, declared) ?: declared
        return listOf(usual) + descriptor.getElementAnnotations(index).filterIsInstance<JsonNames>().flatMap {
            it.names.asList()
        }
    }
}

private const val LOCAL_DATE = "kotlinx.datetime.LocalDate"
private const val INSTANT = "kotlin.time.Instant"

/** The serializers outside this library that report bad text with a plain [IllegalArgumentException]. */
private val SerialDescriptor.reportsBadText: Boolean
    get() = serialName in standardTextTypes || serialName.startsWith("kotlinx.datetime.")

private val standardTextTypes = setOf(INSTANT, "kotlin.time.Duration", "kotlin.uuid.Uuid")

private fun SerialDescriptor.wrongForm(element: JsonElement): Invalid = invalidRoot(
    when {
        element is JsonNull -> RequiredError.Missing
        element !is JsonPrimitive || !element.isString -> WireError.WrongForm
        kind == SerialKind.ENUM -> Parse.Error.UnknownOption(elementNames.toList())
        serialName == LOCAL_DATE -> Parse.Error.NotADate
        serialName == INSTANT -> Parse.Error.NotAnInstant
        else -> WireError.WrongForm
    },
)

private fun Invalid.under(path: FieldPath): Invalid = map { it.under(path) }
