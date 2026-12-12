//region block: polyfills
if (typeof Math.imul === 'undefined') {
  Math.imul = function imul(a, b) {
    return (a & 4.29490176E9) * (b & 65535) + (a & 65535) * (b | 0) | 0;
  };
}
if (typeof ArrayBuffer.isView === 'undefined') {
  ArrayBuffer.isView = function (a) {
    return a != null && a.__proto__ != null && a.__proto__.__proto__ === Int8Array.prototype.__proto__;
  };
}
if (typeof Array.prototype.fill === 'undefined') {
  // Polyfill from https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Array/fill#Polyfill
  Object.defineProperty(Array.prototype, 'fill', {value: function (value) {
    // Steps 1-2.
    if (this == null) {
      throw new TypeError('this is null or not defined');
    }
    var O = Object(this); // Steps 3-5.
    var len = O.length >>> 0; // Steps 6-7.
    var start = arguments[1];
    var relativeStart = start >> 0; // Step 8.
    var k = relativeStart < 0 ? Math.max(len + relativeStart, 0) : Math.min(relativeStart, len); // Steps 9-10.
    var end = arguments[2];
    var relativeEnd = end === undefined ? len : end >> 0; // Step 11.
    var finalValue = relativeEnd < 0 ? Math.max(len + relativeEnd, 0) : Math.min(relativeEnd, len); // Step 12.
    while (k < finalValue) {
      O[k] = value;
      k++;
    }
    ; // Step 13.
    return O;
  }});
}
[Int8Array, Int16Array, Uint16Array, Int32Array, Float32Array, Float64Array].forEach(function (TypedArray) {
  if (typeof TypedArray.prototype.fill === 'undefined') {
    Object.defineProperty(TypedArray.prototype, 'fill', {value: Array.prototype.fill});
  }
});
if (typeof Math.clz32 === 'undefined') {
  Math.clz32 = function (log, LN2) {
    return function (x) {
      var asUint = x >>> 0;
      if (asUint === 0) {
        return 32;
      }
      return 31 - (log(asUint) / LN2 | 0) | 0; // the "| 0" acts like math.floor
    };
  }(Math.log, Math.LN2);
}
//endregion
//region block: imports
var imul_0 = Math.imul;
var isView = ArrayBuffer.isView;
var clz32 = Math.clz32;
//endregion
//region block: pre-declaration
initMetadataForInterface(CharSequence, 'CharSequence');
initMetadataForClass(Number_0, 'Number');
initMetadataForObject(Unit, 'Unit');
initMetadataForClass(Char, 'Char');
initMetadataForInterface(Collection, 'Collection');
initMetadataForInterface(KtList, 'List', VOID, VOID, [Collection]);
initMetadataForInterface(Entry, 'Entry');
initMetadataForInterface(KtMap, 'Map');
initMetadataForInterface(KtSet, 'Set', VOID, VOID, [Collection]);
initMetadataForCompanion(Companion);
initMetadataForClass(Enum, 'Enum');
initMetadataForCompanion(Companion_0);
initMetadataForClass(Long, 'Long', VOID, Number_0);
initMetadataForObject(DoubleCompanionObject, 'DoubleCompanionObject');
initMetadataForClass(AbstractCollection, 'AbstractCollection', VOID, VOID, [Collection]);
initMetadataForClass(AbstractMutableCollection, 'AbstractMutableCollection', VOID, AbstractCollection, [AbstractCollection, Collection]);
initMetadataForClass(IteratorImpl, 'IteratorImpl');
initMetadataForClass(AbstractMutableList, 'AbstractMutableList', VOID, AbstractMutableCollection, [AbstractMutableCollection, KtList, Collection]);
initMetadataForClass(AbstractMap, 'AbstractMap', VOID, VOID, [KtMap]);
initMetadataForClass(AbstractMutableMap, 'AbstractMutableMap', VOID, AbstractMap, [AbstractMap, KtMap]);
initMetadataForClass(AbstractMutableSet, 'AbstractMutableSet', VOID, AbstractMutableCollection, [AbstractMutableCollection, KtSet, Collection]);
initMetadataForCompanion(Companion_1);
initMetadataForClass(ArrayList, 'ArrayList', ArrayList_init_$Create$, AbstractMutableList, [AbstractMutableList, KtList, Collection]);
initMetadataForClass(HashMap, 'HashMap', HashMap_init_$Create$, AbstractMutableMap, [AbstractMutableMap, KtMap]);
initMetadataForClass(HashMapEntrySetBase, 'HashMapEntrySetBase', VOID, AbstractMutableSet, [KtSet, Collection, AbstractMutableSet]);
initMetadataForClass(HashMapEntrySet, 'HashMapEntrySet', VOID, HashMapEntrySetBase);
initMetadataForCompanion(Companion_2);
initMetadataForClass(Itr, 'Itr');
initMetadataForClass(EntriesItr, 'EntriesItr', VOID, Itr);
initMetadataForClass(EntryRef, 'EntryRef', VOID, VOID, [Entry]);
function containsAllEntries(m) {
  var tmp$ret$0;
  $l$block_0: {
    // Inline function 'kotlin.collections.all' call
    var tmp;
    if (isInterface(m, Collection)) {
      tmp = m.isEmpty_y1axqb_k$();
    } else {
      tmp = false;
    }
    if (tmp) {
      tmp$ret$0 = true;
      break $l$block_0;
    }
    var tmp0_iterator = m.iterator_jk1svi_k$();
    while (tmp0_iterator.hasNext_bitz1p_k$()) {
      var element = tmp0_iterator.next_20eer_k$();
      // Inline function 'kotlin.collections.InternalMap.containsAllEntries.<anonymous>' call
      // Inline function 'kotlin.js.unsafeCast' call
      // Inline function 'kotlin.js.asDynamic' call
      var entry = element;
      var tmp_0;
      if (!(entry == null) ? isInterface(entry, Entry) : false) {
        tmp_0 = this.containsOtherEntry_yvdc55_k$(entry);
      } else {
        tmp_0 = false;
      }
      if (!tmp_0) {
        tmp$ret$0 = false;
        break $l$block_0;
      }
    }
    tmp$ret$0 = true;
  }
  return tmp$ret$0;
}
initMetadataForInterface(InternalMap, 'InternalMap');
initMetadataForClass(InternalHashMap, 'InternalHashMap', InternalHashMap_init_$Create$, VOID, [InternalMap]);
initMetadataForClass(LinkedHashMap, 'LinkedHashMap', LinkedHashMap_init_$Create$, HashMap, [HashMap, KtMap]);
initMetadataForClass(Exception, 'Exception', Exception_init_$Create$, Error);
initMetadataForClass(RuntimeException, 'RuntimeException', RuntimeException_init_$Create$, Exception);
initMetadataForClass(IllegalArgumentException, 'IllegalArgumentException', IllegalArgumentException_init_$Create$, RuntimeException);
initMetadataForClass(IndexOutOfBoundsException, 'IndexOutOfBoundsException', IndexOutOfBoundsException_init_$Create$, RuntimeException);
initMetadataForClass(IllegalStateException, 'IllegalStateException', IllegalStateException_init_$Create$, RuntimeException);
initMetadataForClass(UnsupportedOperationException, 'UnsupportedOperationException', UnsupportedOperationException_init_$Create$, RuntimeException);
initMetadataForClass(NoSuchElementException, 'NoSuchElementException', NoSuchElementException_init_$Create$, RuntimeException);
initMetadataForClass(ConcurrentModificationException, 'ConcurrentModificationException', ConcurrentModificationException_init_$Create$, RuntimeException);
initMetadataForClass(NullPointerException, 'NullPointerException', NullPointerException_init_$Create$, RuntimeException);
initMetadataForClass(ClassCastException, 'ClassCastException', ClassCastException_init_$Create$, RuntimeException);
initMetadataForClass(StringBuilder, 'StringBuilder', StringBuilder_init_$Create$_0, VOID, [CharSequence]);
initMetadataForClass(IteratorImpl_0, 'IteratorImpl');
initMetadataForCompanion(Companion_3);
initMetadataForClass(AbstractList, 'AbstractList', VOID, AbstractCollection, [AbstractCollection, KtList]);
initMetadataForCompanion(Companion_4);
initMetadataForCompanion(Companion_5);
initMetadataForObject(EmptyIterator, 'EmptyIterator');
initMetadataForObject(EmptyMap, 'EmptyMap', VOID, VOID, [KtMap]);
initMetadataForClass(IntIterator, 'IntIterator');
initMetadataForObject(EmptySet, 'EmptySet', VOID, VOID, [KtSet]);
initMetadataForClass(EnumEntriesList, 'EnumEntriesList', VOID, AbstractList, [KtList, AbstractList]);
initMetadataForCompanion(Companion_6);
initMetadataForClass(IntProgression, 'IntProgression');
function contains(value) {
  return compareTo(value, this.get_start_iypx6h_k$()) >= 0 && compareTo(value, this.get_endInclusive_r07xpi_k$()) <= 0;
}
initMetadataForInterface(ClosedRange, 'ClosedRange');
initMetadataForClass(IntRange, 'IntRange', VOID, IntProgression, [IntProgression, ClosedRange]);
initMetadataForClass(IntProgressionIterator, 'IntProgressionIterator', VOID, IntIterator);
initMetadataForCompanion(Companion_7);
initMetadataForClass(Point, 'Point');
initMetadataForClass(Action, 'Action', VOID, Enum);
initMetadataForClass(Pose, 'Pose', VOID, Enum);
initMetadataForClass(Hand, 'Hand');
initMetadataForClass(Options, 'Options', Options);
initMetadataForClass(Signal, 'Signal', Signal);
initMetadataForClass(GestureEngine, 'GestureEngine', GestureEngine);
initMetadataForClass(Trainer, 'Trainer');
//endregion
function CharSequence() {
}
function Number_0() {
}
function Unit() {
}
protoOf(Unit).toString = function () {
  return 'kotlin.Unit';
};
var Unit_instance;
function Unit_getInstance() {
  return Unit_instance;
}
function indexOf(_this__u8e3s4, element) {
  if (element == null) {
    var inductionVariable = 0;
    var last = _this__u8e3s4.length - 1 | 0;
    if (inductionVariable <= last)
      do {
        var index = inductionVariable;
        inductionVariable = inductionVariable + 1 | 0;
        if (_this__u8e3s4[index] == null) {
          return index;
        }
      }
       while (inductionVariable <= last);
  } else {
    var inductionVariable_0 = 0;
    var last_0 = _this__u8e3s4.length - 1 | 0;
    if (inductionVariable_0 <= last_0)
      do {
        var index_0 = inductionVariable_0;
        inductionVariable_0 = inductionVariable_0 + 1 | 0;
        if (equals(element, _this__u8e3s4[index_0])) {
          return index_0;
        }
      }
       while (inductionVariable_0 <= last_0);
  }
  return -1;
}
function joinToString(_this__u8e3s4, separator, prefix, postfix, limit, truncated, transform) {
  separator = separator === VOID ? ', ' : separator;
  prefix = prefix === VOID ? '' : prefix;
  postfix = postfix === VOID ? '' : postfix;
  limit = limit === VOID ? -1 : limit;
  truncated = truncated === VOID ? '...' : truncated;
  transform = transform === VOID ? null : transform;
  return joinTo(_this__u8e3s4, StringBuilder_init_$Create$_0(), separator, prefix, postfix, limit, truncated, transform).toString();
}
function joinTo(_this__u8e3s4, buffer, separator, prefix, postfix, limit, truncated, transform) {
  separator = separator === VOID ? ', ' : separator;
  prefix = prefix === VOID ? '' : prefix;
  postfix = postfix === VOID ? '' : postfix;
  limit = limit === VOID ? -1 : limit;
  truncated = truncated === VOID ? '...' : truncated;
  transform = transform === VOID ? null : transform;
  buffer.append_jgojdo_k$(prefix);
  var count = 0;
  var inductionVariable = 0;
  var last = _this__u8e3s4.length;
  $l$loop: while (inductionVariable < last) {
    var element = _this__u8e3s4[inductionVariable];
    inductionVariable = inductionVariable + 1 | 0;
    count = count + 1 | 0;
    if (count > 1) {
      buffer.append_jgojdo_k$(separator);
    }
    if (limit < 0 || count <= limit) {
      appendElement(buffer, element, transform);
    } else
      break $l$loop;
  }
  if (limit >= 0 && count > limit) {
    buffer.append_jgojdo_k$(truncated);
  }
  buffer.append_jgojdo_k$(postfix);
  return buffer;
}
function getOrNull(_this__u8e3s4, index) {
  return (0 <= index ? index <= (_this__u8e3s4.length - 1 | 0) : false) ? _this__u8e3s4[index] : null;
}
function joinToString_0(_this__u8e3s4, separator, prefix, postfix, limit, truncated, transform) {
  separator = separator === VOID ? ', ' : separator;
  prefix = prefix === VOID ? '' : prefix;
  postfix = postfix === VOID ? '' : postfix;
  limit = limit === VOID ? -1 : limit;
  truncated = truncated === VOID ? '...' : truncated;
  transform = transform === VOID ? null : transform;
  return joinTo_0(_this__u8e3s4, StringBuilder_init_$Create$_0(), separator, prefix, postfix, limit, truncated, transform).toString();
}
function joinTo_0(_this__u8e3s4, buffer, separator, prefix, postfix, limit, truncated, transform) {
  separator = separator === VOID ? ', ' : separator;
  prefix = prefix === VOID ? '' : prefix;
  postfix = postfix === VOID ? '' : postfix;
  limit = limit === VOID ? -1 : limit;
  truncated = truncated === VOID ? '...' : truncated;
  transform = transform === VOID ? null : transform;
  buffer.append_jgojdo_k$(prefix);
  var count = 0;
  var tmp0_iterator = _this__u8e3s4.iterator_jk1svi_k$();
  $l$loop: while (tmp0_iterator.hasNext_bitz1p_k$()) {
    var element = tmp0_iterator.next_20eer_k$();
    count = count + 1 | 0;
    if (count > 1) {
      buffer.append_jgojdo_k$(separator);
    }
    if (limit < 0 || count <= limit) {
      appendElement(buffer, element, transform);
    } else
      break $l$loop;
  }
  if (limit >= 0 && count > limit) {
    buffer.append_jgojdo_k$(truncated);
  }
  buffer.append_jgojdo_k$(postfix);
  return buffer;
}
function singleOrNull(_this__u8e3s4) {
  return _this__u8e3s4.get_size_woubt6_k$() === 1 ? _this__u8e3s4.get_c1px32_k$(0) : null;
}
function coerceAtMost(_this__u8e3s4, maximumValue) {
  return _this__u8e3s4 > maximumValue ? maximumValue : _this__u8e3s4;
}
function coerceIn(_this__u8e3s4, minimumValue, maximumValue) {
  if (minimumValue > maximumValue)
    throw IllegalArgumentException_init_$Create$_0('Cannot coerce value to an empty range: maximum ' + maximumValue + ' is less than minimum ' + minimumValue + '.');
  if (_this__u8e3s4 < minimumValue)
    return minimumValue;
  if (_this__u8e3s4 > maximumValue)
    return maximumValue;
  return _this__u8e3s4;
}
function coerceAtLeast(_this__u8e3s4, minimumValue) {
  return _this__u8e3s4 < minimumValue ? minimumValue : _this__u8e3s4;
}
function contains_0(_this__u8e3s4, value) {
  // Inline function 'kotlin.let' call
  // Inline function 'kotlin.contracts.contract' call
  // Inline function 'kotlin.ranges.contains.<anonymous>' call
  var it = toIntExactOrNull(value);
  return !(it == null) ? _this__u8e3s4.contains_3tkdvy_k$(it) : false;
}
function toIntExactOrNull(_this__u8e3s4) {
  return ((new Long(-2147483648, -1)).compareTo_kvbqny_k$(_this__u8e3s4) <= 0 ? _this__u8e3s4.compareTo_kvbqny_k$(new Long(2147483647, 0)) <= 0 : false) ? _this__u8e3s4.toInt_1tsl84_k$() : null;
}
function coerceAtMost_0(_this__u8e3s4, maximumValue) {
  return _this__u8e3s4 > maximumValue ? maximumValue : _this__u8e3s4;
}
function _Char___init__impl__6a9atx(value) {
  return value;
}
function _get_value__a43j40($this) {
  return $this;
}
function toString($this) {
  // Inline function 'kotlin.js.unsafeCast' call
  return String.fromCharCode(_get_value__a43j40($this));
}
function Char() {
}
function KtList() {
}
function Collection() {
}
function Entry() {
}
function KtMap() {
}
function KtSet() {
}
function Companion() {
}
var Companion_instance;
function Companion_getInstance() {
  return Companion_instance;
}
function Enum(name, ordinal) {
  this.name_1 = name;
  this.ordinal_1 = ordinal;
}
protoOf(Enum).compareTo_30rs7w_k$ = function (other) {
  return compareTo(this.ordinal_1, other.ordinal_1);
};
protoOf(Enum).compareTo_hpufkf_k$ = function (other) {
  return this.compareTo_30rs7w_k$(other instanceof Enum ? other : THROW_CCE());
};
protoOf(Enum).equals = function (other) {
  return this === other;
};
protoOf(Enum).hashCode = function () {
  return identityHashCode(this);
};
protoOf(Enum).toString = function () {
  return this.name_1;
};
function toString_0(_this__u8e3s4) {
  var tmp1_elvis_lhs = _this__u8e3s4 == null ? null : toString_1(_this__u8e3s4);
  return tmp1_elvis_lhs == null ? 'null' : tmp1_elvis_lhs;
}
function Companion_0() {
  Companion_instance_0 = this;
  this.MIN_VALUE_1 = new Long(0, -2147483648);
  this.MAX_VALUE_1 = new Long(-1, 2147483647);
  this.SIZE_BYTES_1 = 8;
  this.SIZE_BITS_1 = 64;
}
var Companion_instance_0;
function Companion_getInstance_0() {
  if (Companion_instance_0 == null)
    new Companion_0();
  return Companion_instance_0;
}
function Long(low, high) {
  Companion_getInstance_0();
  Number_0.call(this);
  this.low_1 = low;
  this.high_1 = high;
}
protoOf(Long).compareTo_kvbqny_k$ = function (other) {
  return compare(this, other);
};
protoOf(Long).compareTo_hpufkf_k$ = function (other) {
  return this.compareTo_kvbqny_k$(other instanceof Long ? other : THROW_CCE());
};
protoOf(Long).plus_eydew_k$ = function (other) {
  return add(this, other);
};
protoOf(Long).minus_eam86m_k$ = function (other) {
  return subtract(this, other);
};
protoOf(Long).div_et91rl_k$ = function (other) {
  return divide(this, other);
};
protoOf(Long).unaryMinus_6uz0qp_k$ = function () {
  return this.inv_28kx_k$().plus_eydew_k$(new Long(1, 0));
};
protoOf(Long).inv_28kx_k$ = function () {
  return new Long(~this.low_1, ~this.high_1);
};
protoOf(Long).toInt_1tsl84_k$ = function () {
  return this.low_1;
};
protoOf(Long).toDouble_ygsx0s_k$ = function () {
  return toNumber(this);
};
protoOf(Long).toString = function () {
  return toStringImpl(this, 10);
};
protoOf(Long).equals = function (other) {
  var tmp;
  if (other instanceof Long) {
    tmp = equalsLong(this, other);
  } else {
    tmp = false;
  }
  return tmp;
};
protoOf(Long).hashCode = function () {
  return hashCode_0(this);
};
protoOf(Long).valueOf = function () {
  return this.toDouble_ygsx0s_k$();
};
function implement(interfaces) {
  var maxSize = 1;
  var masks = [];
  var inductionVariable = 0;
  var last = interfaces.length;
  while (inductionVariable < last) {
    var i = interfaces[inductionVariable];
    inductionVariable = inductionVariable + 1 | 0;
    var currentSize = maxSize;
    var tmp1_elvis_lhs = i.prototype.$imask$;
    var imask = tmp1_elvis_lhs == null ? i.$imask$ : tmp1_elvis_lhs;
    if (!(imask == null)) {
      masks.push(imask);
      currentSize = imask.length;
    }
    var iid = i.$metadata$.iid;
    var tmp;
    if (iid == null) {
      tmp = null;
    } else {
      // Inline function 'kotlin.let' call
      // Inline function 'kotlin.contracts.contract' call
      // Inline function 'kotlin.js.implement.<anonymous>' call
      tmp = bitMaskWith(iid);
    }
    var iidImask = tmp;
    if (!(iidImask == null)) {
      masks.push(iidImask);
      currentSize = Math.max(currentSize, iidImask.length);
    }
    if (currentSize > maxSize) {
      maxSize = currentSize;
    }
  }
  return compositeBitMask(maxSize, masks);
}
function bitMaskWith(activeBit) {
  var numberIndex = activeBit >> 5;
  var intArray = new Int32Array(numberIndex + 1 | 0);
  var positionInNumber = activeBit & 31;
  var numberWithSettledBit = 1 << positionInNumber;
  intArray[numberIndex] = intArray[numberIndex] | numberWithSettledBit;
  return intArray;
}
function compositeBitMask(capacity, masks) {
  var tmp = 0;
  var tmp_0 = new Int32Array(capacity);
  while (tmp < capacity) {
    var tmp_1 = tmp;
    var result = 0;
    var inductionVariable = 0;
    var last = masks.length;
    while (inductionVariable < last) {
      var mask = masks[inductionVariable];
      inductionVariable = inductionVariable + 1 | 0;
      if (tmp_1 < mask.length) {
        result = result | mask[tmp_1];
      }
    }
    tmp_0[tmp_1] = result;
    tmp = tmp + 1 | 0;
  }
  return tmp_0;
}
function isBitSet(_this__u8e3s4, possibleActiveBit) {
  var numberIndex = possibleActiveBit >> 5;
  if (numberIndex > _this__u8e3s4.length)
    return false;
  var positionInNumber = possibleActiveBit & 31;
  var numberWithSettledBit = 1 << positionInNumber;
  return !((_this__u8e3s4[numberIndex] & numberWithSettledBit) === 0);
}
function fillArrayVal(array, initValue) {
  var inductionVariable = 0;
  var last = array.length - 1 | 0;
  if (inductionVariable <= last)
    do {
      var i = inductionVariable;
      inductionVariable = inductionVariable + 1 | 0;
      array[i] = initValue;
    }
     while (!(i === last));
  return array;
}
function get_buf() {
  _init_properties_bitUtils_kt__nfcg4k();
  return buf;
}
var buf;
function get_bufFloat64() {
  _init_properties_bitUtils_kt__nfcg4k();
  return bufFloat64;
}
var bufFloat64;
var bufFloat32;
function get_bufInt32() {
  _init_properties_bitUtils_kt__nfcg4k();
  return bufInt32;
}
var bufInt32;
function get_lowIndex() {
  _init_properties_bitUtils_kt__nfcg4k();
  return lowIndex;
}
var lowIndex;
function get_highIndex() {
  _init_properties_bitUtils_kt__nfcg4k();
  return highIndex;
}
var highIndex;
function getNumberHashCode(obj) {
  _init_properties_bitUtils_kt__nfcg4k();
  // Inline function 'kotlin.js.unsafeCast' call
  // Inline function 'kotlin.js.jsBitwiseOr' call
  // Inline function 'kotlin.js.asDynamic' call
  if ((obj | 0) === obj) {
    return numberToInt(obj);
  }
  get_bufFloat64()[0] = obj;
  return imul_0(get_bufInt32()[get_highIndex()], 31) + get_bufInt32()[get_lowIndex()] | 0;
}
var properties_initialized_bitUtils_kt_i2bo3e;
function _init_properties_bitUtils_kt__nfcg4k() {
  if (!properties_initialized_bitUtils_kt_i2bo3e) {
    properties_initialized_bitUtils_kt_i2bo3e = true;
    buf = new ArrayBuffer(8);
    // Inline function 'kotlin.js.unsafeCast' call
    // Inline function 'kotlin.js.asDynamic' call
    bufFloat64 = new Float64Array(get_buf());
    // Inline function 'kotlin.js.unsafeCast' call
    // Inline function 'kotlin.js.asDynamic' call
    bufFloat32 = new Float32Array(get_buf());
    // Inline function 'kotlin.js.unsafeCast' call
    // Inline function 'kotlin.js.asDynamic' call
    bufInt32 = new Int32Array(get_buf());
    // Inline function 'kotlin.run' call
    // Inline function 'kotlin.contracts.contract' call
    // Inline function 'kotlin.js.lowIndex.<anonymous>' call
    get_bufFloat64()[0] = -1.0;
    lowIndex = !(get_bufInt32()[0] === 0) ? 1 : 0;
    highIndex = 1 - get_lowIndex() | 0;
  }
}
function arrayToString(array) {
  return joinToString(array, ', ', '[', ']', VOID, VOID, arrayToString$lambda);
}
function arrayToString$lambda(it) {
  return toString_1(it);
}
function compareTo(a, b) {
  var tmp;
  switch (typeof a) {
    case 'number':
      var tmp_0;
      if (typeof b === 'number') {
        tmp_0 = doubleCompareTo(a, b);
      } else {
        if (b instanceof Long) {
          tmp_0 = doubleCompareTo(a, b.toDouble_ygsx0s_k$());
        } else {
          tmp_0 = primitiveCompareTo(a, b);
        }
      }

      tmp = tmp_0;
      break;
    case 'string':
    case 'boolean':
      tmp = primitiveCompareTo(a, b);
      break;
    default:
      tmp = compareToDoNotIntrinsicify(a, b);
      break;
  }
  return tmp;
}
function doubleCompareTo(a, b) {
  var tmp;
  if (a < b) {
    tmp = -1;
  } else if (a > b) {
    tmp = 1;
  } else if (a === b) {
    var tmp_0;
    if (a !== 0) {
      tmp_0 = 0;
    } else {
      // Inline function 'kotlin.js.asDynamic' call
      var ia = 1 / a;
      var tmp_1;
      // Inline function 'kotlin.js.asDynamic' call
      if (ia === 1 / b) {
        tmp_1 = 0;
      } else {
        if (ia < 0) {
          tmp_1 = -1;
        } else {
          tmp_1 = 1;
        }
      }
      tmp_0 = tmp_1;
    }
    tmp = tmp_0;
  } else if (a !== a) {
    tmp = b !== b ? 0 : 1;
  } else {
    tmp = -1;
  }
  return tmp;
}
function primitiveCompareTo(a, b) {
  return a < b ? -1 : a > b ? 1 : 0;
}
function compareToDoNotIntrinsicify(a, b) {
  return a.compareTo_hpufkf_k$(b);
}
function identityHashCode(obj) {
  return getObjectHashCode(obj);
}
function getObjectHashCode(obj) {
  // Inline function 'kotlin.js.jsIn' call
  if (!('kotlinHashCodeValue$' in obj)) {
    var hash = calculateRandomHash();
    var descriptor = new Object();
    descriptor.value = hash;
    descriptor.enumerable = false;
    Object.defineProperty(obj, 'kotlinHashCodeValue$', descriptor);
  }
  // Inline function 'kotlin.js.unsafeCast' call
  return obj['kotlinHashCodeValue$'];
}
function calculateRandomHash() {
  // Inline function 'kotlin.js.jsBitwiseOr' call
  return Math.random() * 4.294967296E9 | 0;
}
function objectCreate(proto) {
  proto = proto === VOID ? null : proto;
  return Object.create(proto);
}
function defineProp(obj, name, getter, setter) {
  return Object.defineProperty(obj, name, {configurable: true, get: getter, set: setter});
}
function toString_1(o) {
  var tmp;
  if (o == null) {
    tmp = 'null';
  } else if (isArrayish(o)) {
    tmp = '[...]';
  } else if (!(typeof o.toString === 'function')) {
    tmp = anyToString(o);
  } else {
    // Inline function 'kotlin.js.unsafeCast' call
    tmp = o.toString();
  }
  return tmp;
}
function anyToString(o) {
  return Object.prototype.toString.call(o);
}
function hashCode(obj) {
  if (obj == null)
    return 0;
  var typeOf = typeof obj;
  var tmp;
  switch (typeOf) {
    case 'object':
      tmp = 'function' === typeof obj.hashCode ? obj.hashCode() : getObjectHashCode(obj);
      break;
    case 'function':
      tmp = getObjectHashCode(obj);
      break;
    case 'number':
      tmp = getNumberHashCode(obj);
      break;
    case 'boolean':
      // Inline function 'kotlin.js.unsafeCast' call

      tmp = getBooleanHashCode(obj);
      break;
    case 'string':
      tmp = getStringHashCode(String(obj));
      break;
    case 'bigint':
      tmp = getBigIntHashCode(obj);
      break;
    case 'symbol':
      tmp = getSymbolHashCode(obj);
      break;
    default:
      tmp = function () {
        throw new Error('Unexpected typeof `' + typeOf + '`');
      }();
      break;
  }
  return tmp;
}
function getBooleanHashCode(value) {
  return value ? 1231 : 1237;
}
function getStringHashCode(str) {
  var hash = 0;
  var length = str.length;
  var inductionVariable = 0;
  var last = length - 1 | 0;
  if (inductionVariable <= last)
    do {
      var i = inductionVariable;
      inductionVariable = inductionVariable + 1 | 0;
      // Inline function 'kotlin.js.asDynamic' call
      var code = str.charCodeAt(i);
      hash = imul_0(hash, 31) + code | 0;
    }
     while (!(i === last));
  return hash;
}
function getBigIntHashCode(value) {
  var shiftNumber = BigInt(32);
  var MASK = BigInt(4.294967295E9);
  var bigNumber = value < 0 ? -value : value;
  var hashCode = 0;
  var signum = value < 0 ? -1 : 1;
  while (bigNumber != 0) {
    // Inline function 'kotlin.js.unsafeCast' call
    var chunk = Number(bigNumber & MASK);
    hashCode = imul_0(31, hashCode) + chunk | 0;
    bigNumber = bigNumber >> shiftNumber;
  }
  return imul_0(hashCode, signum);
}
function getSymbolHashCode(value) {
  var hashCodeMap = symbolIsSharable(value) ? getSymbolMap() : getSymbolWeakMap();
  var cachedHashCode = hashCodeMap.get(value);
  if (cachedHashCode !== VOID)
    return cachedHashCode;
  var hash = calculateRandomHash();
  hashCodeMap.set(value, hash);
  return hash;
}
function symbolIsSharable(symbol) {
  return Symbol.keyFor(symbol) != VOID;
}
function getSymbolMap() {
  if (symbolMap === VOID) {
    symbolMap = new Map();
  }
  return symbolMap;
}
function getSymbolWeakMap() {
  if (symbolWeakMap === VOID) {
    symbolWeakMap = new WeakMap();
  }
  return symbolWeakMap;
}
var symbolMap;
var symbolWeakMap;
function equals(obj1, obj2) {
  if (obj1 == null) {
    return obj2 == null;
  }
  if (obj2 == null) {
    return false;
  }
  if (typeof obj1 === 'object' && typeof obj1.equals === 'function') {
    return obj1.equals(obj2);
  }
  if (obj1 !== obj1) {
    return obj2 !== obj2;
  }
  if (typeof obj1 === 'number' && typeof obj2 === 'number') {
    var tmp;
    if (obj1 === obj2) {
      var tmp_0;
      if (obj1 !== 0) {
        tmp_0 = true;
      } else {
        // Inline function 'kotlin.js.asDynamic' call
        var tmp_1 = 1 / obj1;
        // Inline function 'kotlin.js.asDynamic' call
        tmp_0 = tmp_1 === 1 / obj2;
      }
      tmp = tmp_0;
    } else {
      tmp = false;
    }
    return tmp;
  }
  return obj1 === obj2;
}
function unboxIntrinsic(x) {
  var message = 'Should be lowered';
  throw IllegalStateException_init_$Create$_0(toString_1(message));
}
function captureStack(instance, constructorFunction) {
  if (Error.captureStackTrace != null) {
    Error.captureStackTrace(instance, constructorFunction);
  } else {
    // Inline function 'kotlin.js.asDynamic' call
    instance.stack = (new Error()).stack;
  }
}
function protoOf(constructor) {
  return constructor.prototype;
}
function extendThrowable(this_, message, cause) {
  Error.call(this_);
  setPropertiesToThrowableInstance(this_, message, cause);
}
function setPropertiesToThrowableInstance(this_, message, cause) {
  var errorInfo = calculateErrorInfo(Object.getPrototypeOf(this_));
  if ((errorInfo & 1) === 0) {
    var tmp;
    if (message == null) {
      var tmp_0;
      if (!(message === null)) {
        var tmp1_elvis_lhs = cause == null ? null : cause.toString();
        tmp_0 = tmp1_elvis_lhs == null ? VOID : tmp1_elvis_lhs;
      } else {
        tmp_0 = VOID;
      }
      tmp = tmp_0;
    } else {
      tmp = message;
    }
    this_.message = tmp;
  }
  if ((errorInfo & 2) === 0) {
    this_.cause = cause;
  }
  this_.name = Object.getPrototypeOf(this_).constructor.name;
}
function ensureNotNull(v) {
  var tmp;
  if (v == null) {
    THROW_NPE();
  } else {
    tmp = v;
  }
  return tmp;
}
function THROW_NPE() {
  throw NullPointerException_init_$Create$();
}
function THROW_CCE() {
  throw ClassCastException_init_$Create$();
}
function THROW_IAE(msg) {
  throw IllegalArgumentException_init_$Create$_0(msg);
}
function get_ZERO() {
  _init_properties_longJs_kt__elc2w5();
  return ZERO;
}
var ZERO;
function get_ONE() {
  _init_properties_longJs_kt__elc2w5();
  return ONE;
}
var ONE;
function get_NEG_ONE() {
  _init_properties_longJs_kt__elc2w5();
  return NEG_ONE;
}
var NEG_ONE;
function get_MAX_VALUE() {
  _init_properties_longJs_kt__elc2w5();
  return MAX_VALUE;
}
var MAX_VALUE;
function get_MIN_VALUE() {
  _init_properties_longJs_kt__elc2w5();
  return MIN_VALUE;
}
var MIN_VALUE;
function get_TWO_PWR_24_() {
  _init_properties_longJs_kt__elc2w5();
  return TWO_PWR_24_;
}
var TWO_PWR_24_;
function compare(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  if (equalsLong(_this__u8e3s4, other)) {
    return 0;
  }
  var thisNeg = isNegative(_this__u8e3s4);
  var otherNeg = isNegative(other);
  return thisNeg && !otherNeg ? -1 : !thisNeg && otherNeg ? 1 : isNegative(subtract(_this__u8e3s4, other)) ? -1 : 1;
}
function add(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  var a48 = _this__u8e3s4.high_1 >>> 16 | 0;
  var a32 = _this__u8e3s4.high_1 & 65535;
  var a16 = _this__u8e3s4.low_1 >>> 16 | 0;
  var a00 = _this__u8e3s4.low_1 & 65535;
  var b48 = other.high_1 >>> 16 | 0;
  var b32 = other.high_1 & 65535;
  var b16 = other.low_1 >>> 16 | 0;
  var b00 = other.low_1 & 65535;
  var c48 = 0;
  var c32 = 0;
  var c16 = 0;
  var c00 = 0;
  c00 = c00 + (a00 + b00 | 0) | 0;
  c16 = c16 + (c00 >>> 16 | 0) | 0;
  c00 = c00 & 65535;
  c16 = c16 + (a16 + b16 | 0) | 0;
  c32 = c32 + (c16 >>> 16 | 0) | 0;
  c16 = c16 & 65535;
  c32 = c32 + (a32 + b32 | 0) | 0;
  c48 = c48 + (c32 >>> 16 | 0) | 0;
  c32 = c32 & 65535;
  c48 = c48 + (a48 + b48 | 0) | 0;
  c48 = c48 & 65535;
  return new Long(c16 << 16 | c00, c48 << 16 | c32);
}
function subtract(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  return add(_this__u8e3s4, other.unaryMinus_6uz0qp_k$());
}
function multiply(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  if (isZero(_this__u8e3s4)) {
    return get_ZERO();
  } else if (isZero(other)) {
    return get_ZERO();
  }
  if (equalsLong(_this__u8e3s4, get_MIN_VALUE())) {
    return isOdd(other) ? get_MIN_VALUE() : get_ZERO();
  } else if (equalsLong(other, get_MIN_VALUE())) {
    return isOdd(_this__u8e3s4) ? get_MIN_VALUE() : get_ZERO();
  }
  if (isNegative(_this__u8e3s4)) {
    var tmp;
    if (isNegative(other)) {
      tmp = multiply(negate(_this__u8e3s4), negate(other));
    } else {
      tmp = negate(multiply(negate(_this__u8e3s4), other));
    }
    return tmp;
  } else if (isNegative(other)) {
    return negate(multiply(_this__u8e3s4, negate(other)));
  }
  if (lessThan(_this__u8e3s4, get_TWO_PWR_24_()) && lessThan(other, get_TWO_PWR_24_())) {
    return fromNumber(toNumber(_this__u8e3s4) * toNumber(other));
  }
  var a48 = _this__u8e3s4.high_1 >>> 16 | 0;
  var a32 = _this__u8e3s4.high_1 & 65535;
  var a16 = _this__u8e3s4.low_1 >>> 16 | 0;
  var a00 = _this__u8e3s4.low_1 & 65535;
  var b48 = other.high_1 >>> 16 | 0;
  var b32 = other.high_1 & 65535;
  var b16 = other.low_1 >>> 16 | 0;
  var b00 = other.low_1 & 65535;
  var c48 = 0;
  var c32 = 0;
  var c16 = 0;
  var c00 = 0;
  c00 = c00 + imul_0(a00, b00) | 0;
  c16 = c16 + (c00 >>> 16 | 0) | 0;
  c00 = c00 & 65535;
  c16 = c16 + imul_0(a16, b00) | 0;
  c32 = c32 + (c16 >>> 16 | 0) | 0;
  c16 = c16 & 65535;
  c16 = c16 + imul_0(a00, b16) | 0;
  c32 = c32 + (c16 >>> 16 | 0) | 0;
  c16 = c16 & 65535;
  c32 = c32 + imul_0(a32, b00) | 0;
  c48 = c48 + (c32 >>> 16 | 0) | 0;
  c32 = c32 & 65535;
  c32 = c32 + imul_0(a16, b16) | 0;
  c48 = c48 + (c32 >>> 16 | 0) | 0;
  c32 = c32 & 65535;
  c32 = c32 + imul_0(a00, b32) | 0;
  c48 = c48 + (c32 >>> 16 | 0) | 0;
  c32 = c32 & 65535;
  c48 = c48 + (((imul_0(a48, b00) + imul_0(a32, b16) | 0) + imul_0(a16, b32) | 0) + imul_0(a00, b48) | 0) | 0;
  c48 = c48 & 65535;
  return new Long(c16 << 16 | c00, c48 << 16 | c32);
}
function divide(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  if (isZero(other)) {
    throw Exception_init_$Create$_0('division by zero');
  } else if (isZero(_this__u8e3s4)) {
    return get_ZERO();
  }
  if (equalsLong(_this__u8e3s4, get_MIN_VALUE())) {
    if (equalsLong(other, get_ONE()) || equalsLong(other, get_NEG_ONE())) {
      return get_MIN_VALUE();
    } else if (equalsLong(other, get_MIN_VALUE())) {
      return get_ONE();
    } else {
      var halfThis = shiftRight(_this__u8e3s4, 1);
      var approx = shiftLeft(halfThis.div_et91rl_k$(other), 1);
      if (equalsLong(approx, get_ZERO())) {
        return isNegative(other) ? get_ONE() : get_NEG_ONE();
      } else {
        var rem = subtract(_this__u8e3s4, multiply(other, approx));
        return add(approx, rem.div_et91rl_k$(other));
      }
    }
  } else if (equalsLong(other, get_MIN_VALUE())) {
    return get_ZERO();
  }
  if (isNegative(_this__u8e3s4)) {
    var tmp;
    if (isNegative(other)) {
      tmp = negate(_this__u8e3s4).div_et91rl_k$(negate(other));
    } else {
      tmp = negate(negate(_this__u8e3s4).div_et91rl_k$(other));
    }
    return tmp;
  } else if (isNegative(other)) {
    return negate(_this__u8e3s4.div_et91rl_k$(negate(other)));
  }
  var res = get_ZERO();
  var rem_0 = _this__u8e3s4;
  while (greaterThanOrEqual(rem_0, other)) {
    var approxDouble = toNumber(rem_0) / toNumber(other);
    var approx2 = Math.max(1.0, Math.floor(approxDouble));
    var log2 = Math.ceil(Math.log(approx2) / Math.LN2);
    var delta = log2 <= 48 ? 1.0 : Math.pow(2.0, log2 - 48);
    var approxRes = fromNumber(approx2);
    var approxRem = multiply(approxRes, other);
    while (isNegative(approxRem) || greaterThan(approxRem, rem_0)) {
      approx2 = approx2 - delta;
      approxRes = fromNumber(approx2);
      approxRem = multiply(approxRes, other);
    }
    if (isZero(approxRes)) {
      approxRes = get_ONE();
    }
    res = add(res, approxRes);
    rem_0 = subtract(rem_0, approxRem);
  }
  return res;
}
function shiftLeft(_this__u8e3s4, numBits) {
  _init_properties_longJs_kt__elc2w5();
  var numBits_0 = numBits & 63;
  if (numBits_0 === 0) {
    return _this__u8e3s4;
  } else {
    if (numBits_0 < 32) {
      return new Long(_this__u8e3s4.low_1 << numBits_0, _this__u8e3s4.high_1 << numBits_0 | (_this__u8e3s4.low_1 >>> (32 - numBits_0 | 0) | 0));
    } else {
      return new Long(0, _this__u8e3s4.low_1 << (numBits_0 - 32 | 0));
    }
  }
}
function shiftRight(_this__u8e3s4, numBits) {
  _init_properties_longJs_kt__elc2w5();
  var numBits_0 = numBits & 63;
  if (numBits_0 === 0) {
    return _this__u8e3s4;
  } else {
    if (numBits_0 < 32) {
      return new Long(_this__u8e3s4.low_1 >>> numBits_0 | 0 | _this__u8e3s4.high_1 << (32 - numBits_0 | 0), _this__u8e3s4.high_1 >> numBits_0);
    } else {
      return new Long(_this__u8e3s4.high_1 >> (numBits_0 - 32 | 0), _this__u8e3s4.high_1 >= 0 ? 0 : -1);
    }
  }
}
function toNumber(_this__u8e3s4) {
  _init_properties_longJs_kt__elc2w5();
  return _this__u8e3s4.high_1 * 4.294967296E9 + getLowBitsUnsigned(_this__u8e3s4);
}
function toStringImpl(_this__u8e3s4, radix) {
  _init_properties_longJs_kt__elc2w5();
  if (radix < 2 || 36 < radix) {
    throw Exception_init_$Create$_0('radix out of range: ' + radix);
  }
  if (isZero(_this__u8e3s4)) {
    return '0';
  }
  if (isNegative(_this__u8e3s4)) {
    if (equalsLong(_this__u8e3s4, get_MIN_VALUE())) {
      var radixLong = fromInt(radix);
      var div = _this__u8e3s4.div_et91rl_k$(radixLong);
      var rem = subtract(multiply(div, radixLong), _this__u8e3s4).toInt_1tsl84_k$();
      var tmp = toStringImpl(div, radix);
      // Inline function 'kotlin.js.unsafeCast' call
      // Inline function 'kotlin.js.asDynamic' call
      return tmp + rem.toString(radix);
    } else {
      return '-' + toStringImpl(negate(_this__u8e3s4), radix);
    }
  }
  var digitsPerTime = radix === 2 ? 31 : radix <= 10 ? 9 : radix <= 21 ? 7 : radix <= 35 ? 6 : 5;
  var radixToPower = fromNumber(Math.pow(radix, digitsPerTime));
  var rem_0 = _this__u8e3s4;
  var result = '';
  while (true) {
    var remDiv = rem_0.div_et91rl_k$(radixToPower);
    var intval = subtract(rem_0, multiply(remDiv, radixToPower)).toInt_1tsl84_k$();
    // Inline function 'kotlin.js.unsafeCast' call
    // Inline function 'kotlin.js.asDynamic' call
    var digits = intval.toString(radix);
    rem_0 = remDiv;
    if (isZero(rem_0)) {
      return digits + result;
    } else {
      while (digits.length < digitsPerTime) {
        digits = '0' + digits;
      }
      result = digits + result;
    }
  }
}
function equalsLong(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  return _this__u8e3s4.high_1 === other.high_1 && _this__u8e3s4.low_1 === other.low_1;
}
function hashCode_0(l) {
  _init_properties_longJs_kt__elc2w5();
  return l.low_1 ^ l.high_1;
}
function fromInt(value) {
  _init_properties_longJs_kt__elc2w5();
  return new Long(value, value < 0 ? -1 : 0);
}
function isNegative(_this__u8e3s4) {
  _init_properties_longJs_kt__elc2w5();
  return _this__u8e3s4.high_1 < 0;
}
function isZero(_this__u8e3s4) {
  _init_properties_longJs_kt__elc2w5();
  return _this__u8e3s4.high_1 === 0 && _this__u8e3s4.low_1 === 0;
}
function isOdd(_this__u8e3s4) {
  _init_properties_longJs_kt__elc2w5();
  return (_this__u8e3s4.low_1 & 1) === 1;
}
function negate(_this__u8e3s4) {
  _init_properties_longJs_kt__elc2w5();
  return _this__u8e3s4.unaryMinus_6uz0qp_k$();
}
function lessThan(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  return compare(_this__u8e3s4, other) < 0;
}
function fromNumber(value) {
  _init_properties_longJs_kt__elc2w5();
  if (isNaN_0(value)) {
    return get_ZERO();
  } else if (value <= -9.223372036854776E18) {
    return get_MIN_VALUE();
  } else if (value + 1 >= 9.223372036854776E18) {
    return get_MAX_VALUE();
  } else if (value < 0) {
    return negate(fromNumber(-value));
  } else {
    var twoPwr32 = 4.294967296E9;
    // Inline function 'kotlin.js.jsBitwiseOr' call
    var tmp = value % twoPwr32 | 0;
    // Inline function 'kotlin.js.jsBitwiseOr' call
    var tmp$ret$1 = value / twoPwr32 | 0;
    return new Long(tmp, tmp$ret$1);
  }
}
function greaterThan(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  return compare(_this__u8e3s4, other) > 0;
}
function greaterThanOrEqual(_this__u8e3s4, other) {
  _init_properties_longJs_kt__elc2w5();
  return compare(_this__u8e3s4, other) >= 0;
}
function getLowBitsUnsigned(_this__u8e3s4) {
  _init_properties_longJs_kt__elc2w5();
  return _this__u8e3s4.low_1 >= 0 ? _this__u8e3s4.low_1 : 4.294967296E9 + _this__u8e3s4.low_1;
}
var properties_initialized_longJs_kt_4syf89;
function _init_properties_longJs_kt__elc2w5() {
  if (!properties_initialized_longJs_kt_4syf89) {
    properties_initialized_longJs_kt_4syf89 = true;
    ZERO = fromInt(0);
    ONE = fromInt(1);
    NEG_ONE = fromInt(-1);
    MAX_VALUE = new Long(-1, 2147483647);
    MIN_VALUE = new Long(0, -2147483648);
    TWO_PWR_24_ = fromInt(16777216);
  }
}
function createMetadata(kind, name, defaultConstructor, associatedObjectKey, associatedObjects, suspendArity) {
  var undef = VOID;
  var iid = kind === 'interface' ? generateInterfaceId() : VOID;
  return {kind: kind, simpleName: name, associatedObjectKey: associatedObjectKey, associatedObjects: associatedObjects, suspendArity: suspendArity, $kClass$: undef, defaultConstructor: defaultConstructor, iid: iid};
}
function generateInterfaceId() {
  if (globalInterfaceId === VOID) {
    globalInterfaceId = 0;
  }
  // Inline function 'kotlin.js.unsafeCast' call
  globalInterfaceId = globalInterfaceId + 1 | 0;
  // Inline function 'kotlin.js.unsafeCast' call
  return globalInterfaceId;
}
var globalInterfaceId;
function initMetadataFor(kind, ctor, name, defaultConstructor, parent, interfaces, suspendArity, associatedObjectKey, associatedObjects) {
  if (!(parent == null)) {
    ctor.prototype = Object.create(parent.prototype);
    ctor.prototype.constructor = ctor;
  }
  var metadata = createMetadata(kind, name, defaultConstructor, associatedObjectKey, associatedObjects, suspendArity);
  ctor.$metadata$ = metadata;
  if (!(interfaces == null)) {
    var receiver = !equals(metadata.iid, VOID) ? ctor : ctor.prototype;
    receiver.$imask$ = implement(interfaces);
  }
}
function initMetadataForClass(ctor, name, defaultConstructor, parent, interfaces, suspendArity, associatedObjectKey, associatedObjects) {
  var kind = 'class';
  initMetadataFor(kind, ctor, name, defaultConstructor, parent, interfaces, suspendArity, associatedObjectKey, associatedObjects);
}
function initMetadataForObject(ctor, name, defaultConstructor, parent, interfaces, suspendArity, associatedObjectKey, associatedObjects) {
  var kind = 'object';
  initMetadataFor(kind, ctor, name, defaultConstructor, parent, interfaces, suspendArity, associatedObjectKey, associatedObjects);
}
function initMetadataForInterface(ctor, name, defaultConstructor, parent, interfaces, suspendArity, associatedObjectKey, associatedObjects) {
  var kind = 'interface';
  initMetadataFor(kind, ctor, name, defaultConstructor, parent, interfaces, suspendArity, associatedObjectKey, associatedObjects);
}
function initMetadataForLambda(ctor, parent, interfaces, suspendArity) {
  initMetadataForClass(ctor, 'Lambda', VOID, parent, interfaces, suspendArity, VOID, VOID);
}
function initMetadataForCoroutine(ctor, parent, interfaces, suspendArity) {
  initMetadataForClass(ctor, 'Coroutine', VOID, parent, interfaces, suspendArity, VOID, VOID);
}
function initMetadataForFunctionReference(ctor, parent, interfaces, suspendArity) {
  initMetadataForClass(ctor, 'FunctionReference', VOID, parent, interfaces, suspendArity, VOID, VOID);
}
function initMetadataForCompanion(ctor, parent, interfaces, suspendArity) {
  initMetadataForObject(ctor, 'Companion', VOID, parent, interfaces, suspendArity, VOID, VOID);
}
function numberToInt(a) {
  var tmp;
  if (a instanceof Long) {
    tmp = a.toInt_1tsl84_k$();
  } else {
    tmp = doubleToInt(a);
  }
  return tmp;
}
function doubleToInt(a) {
  var tmp;
  if (a > 2147483647) {
    tmp = 2147483647;
  } else if (a < -2147483648) {
    tmp = -2147483648;
  } else {
    // Inline function 'kotlin.js.jsBitwiseOr' call
    tmp = a | 0;
  }
  return tmp;
}
function numberToLong(a) {
  var tmp;
  if (a instanceof Long) {
    tmp = a;
  } else {
    tmp = fromNumber(a);
  }
  return tmp;
}
function toLong(a) {
  return fromInt(a);
}
function DoubleCompanionObject() {
  this.MIN_VALUE = 4.9E-324;
  this.MAX_VALUE = 1.7976931348623157E308;
  this.POSITIVE_INFINITY = Infinity;
  this.NEGATIVE_INFINITY = -Infinity;
  this.NaN = NaN;
  this.SIZE_BYTES = 8;
  this.SIZE_BITS = 64;
}
protoOf(DoubleCompanionObject).get_MIN_VALUE_7nmmor_k$ = function () {
  return this.MIN_VALUE;
};
protoOf(DoubleCompanionObject).get_MAX_VALUE_54a9lf_k$ = function () {
  return this.MAX_VALUE;
};
protoOf(DoubleCompanionObject).get_POSITIVE_INFINITY_yq30fv_k$ = function () {
  return this.POSITIVE_INFINITY;
};
protoOf(DoubleCompanionObject).get_NEGATIVE_INFINITY_e9bp9z_k$ = function () {
  return this.NEGATIVE_INFINITY;
};
protoOf(DoubleCompanionObject).get_NaN_18jnv2_k$ = function () {
  return this.NaN;
};
protoOf(DoubleCompanionObject).get_SIZE_BYTES_qphg4q_k$ = function () {
  return this.SIZE_BYTES;
};
protoOf(DoubleCompanionObject).get_SIZE_BITS_7qhjj9_k$ = function () {
  return this.SIZE_BITS;
};
var DoubleCompanionObject_instance;
function DoubleCompanionObject_getInstance() {
  return DoubleCompanionObject_instance;
}
function numberRangeToNumber(start, endInclusive) {
  return new IntRange(start, endInclusive);
}
function isArrayish(o) {
  return isJsArray(o) || isView(o);
}
function isJsArray(obj) {
  // Inline function 'kotlin.js.unsafeCast' call
  return Array.isArray(obj);
}
function isInterface(obj, iface) {
  return isInterfaceImpl(obj, iface.$metadata$.iid);
}
function isInterfaceImpl(obj, iface) {
  // Inline function 'kotlin.js.unsafeCast' call
  var tmp0_elvis_lhs = obj.$imask$;
  var tmp;
  if (tmp0_elvis_lhs == null) {
    return false;
  } else {
    tmp = tmp0_elvis_lhs;
  }
  var mask = tmp;
  return isBitSet(mask, iface);
}
function isCharSequence(value) {
  return typeof value === 'string' || isInterface(value, CharSequence);
}
function calculateErrorInfo(proto) {
  var tmp0_safe_receiver = proto.constructor;
  var metadata = tmp0_safe_receiver == null ? null : tmp0_safe_receiver.$metadata$;
  var tmp2_safe_receiver = metadata == null ? null : metadata.errorInfo;
  if (tmp2_safe_receiver == null)
    null;
  else {
    // Inline function 'kotlin.let' call
    // Inline function 'kotlin.contracts.contract' call
    return tmp2_safe_receiver;
  }
  var result = 0;
  if (hasProp(proto, 'message'))
    result = result | 1;
  if (hasProp(proto, 'cause'))
    result = result | 2;
  if (!(result === 3)) {
    var parentProto = getPrototypeOf(proto);
    if (parentProto != Error.prototype) {
      result = result | calculateErrorInfo(parentProto);
    }
  }
  if (!(metadata == null)) {
    metadata.errorInfo = result;
  }
  return result;
}
function hasProp(proto, propName) {
  return proto.hasOwnProperty(propName);
}
function getPrototypeOf(obj) {
  return Object.getPrototypeOf(obj);
}
function get_VOID() {
  _init_properties_void_kt__3zg9as();
  return VOID;
}
var VOID;
var properties_initialized_void_kt_e4ret2;
function _init_properties_void_kt__3zg9as() {
  if (!properties_initialized_void_kt_e4ret2) {
    properties_initialized_void_kt_e4ret2 = true;
    VOID = void 0;
  }
}
function copyOf(_this__u8e3s4, newSize) {
  // Inline function 'kotlin.require' call
  // Inline function 'kotlin.contracts.contract' call
  if (!(newSize >= 0)) {
    // Inline function 'kotlin.collections.copyOf.<anonymous>' call
    var message = 'Invalid new array size: ' + newSize + '.';
    throw IllegalArgumentException_init_$Create$_0(toString_1(message));
  }
  return fillFrom(_this__u8e3s4, new Int32Array(newSize));
}
function copyOf_0(_this__u8e3s4, newSize) {
  // Inline function 'kotlin.require' call
  // Inline function 'kotlin.contracts.contract' call
  if (!(newSize >= 0)) {
    // Inline function 'kotlin.collections.copyOf.<anonymous>' call
    var message = 'Invalid new array size: ' + newSize + '.';
    throw IllegalArgumentException_init_$Create$_0(toString_1(message));
  }
  return arrayCopyResize(_this__u8e3s4, newSize, null);
}
function isNaN_0(_this__u8e3s4) {
  return !(_this__u8e3s4 === _this__u8e3s4);
}
function isFinite(_this__u8e3s4) {
  return !isInfinite(_this__u8e3s4) && !isNaN_0(_this__u8e3s4);
}
function isInfinite(_this__u8e3s4) {
  var tmp;
  if (_this__u8e3s4 === Infinity) {
    tmp = true;
  } else {
    tmp = _this__u8e3s4 === -Infinity;
  }
  return tmp;
}
function takeHighestOneBit(_this__u8e3s4) {
  var tmp;
  if (_this__u8e3s4 === 0) {
    tmp = 0;
  } else {
    // Inline function 'kotlin.countLeadingZeroBits' call
    tmp = 1 << (31 - clz32(_this__u8e3s4) | 0);
  }
  return tmp;
}
function collectionToArray(collection) {
  return collectionToArrayCommonImpl(collection);
}
function mapCapacity(expectedSize) {
  return expectedSize;
}
function AbstractMutableCollection() {
  AbstractCollection.call(this);
}
protoOf(AbstractMutableCollection).toJSON = function () {
  return this.toArray();
};
protoOf(AbstractMutableCollection).checkIsMutable_jn1ih0_k$ = function () {
};
function IteratorImpl($outer) {
  this.$this_1 = $outer;
  this.index_1 = 0;
  this.last_1 = -1;
}
protoOf(IteratorImpl).hasNext_bitz1p_k$ = function () {
  return this.index_1 < this.$this_1.get_size_woubt6_k$();
};
protoOf(IteratorImpl).next_20eer_k$ = function () {
  if (!this.hasNext_bitz1p_k$())
    throw NoSuchElementException_init_$Create$();
  var tmp = this;
  var tmp1 = this.index_1;
  this.index_1 = tmp1 + 1 | 0;
  tmp.last_1 = tmp1;
  return this.$this_1.get_c1px32_k$(this.last_1);
};
function AbstractMutableList() {
  AbstractMutableCollection.call(this);
  this.modCount_1 = 0;
}
protoOf(AbstractMutableList).add_utx5q5_k$ = function (element) {
  this.checkIsMutable_jn1ih0_k$();
  this.add_dl6gt3_k$(this.get_size_woubt6_k$(), element);
  return true;
};
protoOf(AbstractMutableList).iterator_jk1svi_k$ = function () {
  return new IteratorImpl(this);
};
protoOf(AbstractMutableList).contains_aljjnj_k$ = function (element) {
  return this.indexOf_si1fv9_k$(element) >= 0;
};
protoOf(AbstractMutableList).indexOf_si1fv9_k$ = function (element) {
  var tmp$ret$1;
  $l$block: {
    // Inline function 'kotlin.collections.indexOfFirst' call
    var index = 0;
    var tmp0_iterator = this.iterator_jk1svi_k$();
    while (tmp0_iterator.hasNext_bitz1p_k$()) {
      var item = tmp0_iterator.next_20eer_k$();
      // Inline function 'kotlin.collections.AbstractMutableList.indexOf.<anonymous>' call
      if (equals(item, element)) {
        tmp$ret$1 = index;
        break $l$block;
      }
      index = index + 1 | 0;
    }
    tmp$ret$1 = -1;
  }
  return tmp$ret$1;
};
protoOf(AbstractMutableList).equals = function (other) {
  if (other === this)
    return true;
  if (!(!(other == null) ? isInterface(other, KtList) : false))
    return false;
  return Companion_instance_3.orderedEquals_jt170c_k$(this, other);
};
protoOf(AbstractMutableList).hashCode = function () {
  return Companion_instance_3.orderedHashCode_srkix_k$(this);
};
function AbstractMutableMap() {
  AbstractMap.call(this);
  this.keysView_1 = null;
  this.valuesView_1 = null;
}
function AbstractMutableSet() {
  AbstractMutableCollection.call(this);
}
protoOf(AbstractMutableSet).equals = function (other) {
  if (other === this)
    return true;
  if (!(!(other == null) ? isInterface(other, KtSet) : false))
    return false;
  return Companion_instance_5.setEquals_mjzluv_k$(this, other);
};
protoOf(AbstractMutableSet).hashCode = function () {
  return Companion_instance_5.unorderedHashCode_8c2ypq_k$(this);
};
function arrayOfUninitializedElements(capacity) {
  // Inline function 'kotlin.require' call
  // Inline function 'kotlin.contracts.contract' call
  if (!(capacity >= 0)) {
    // Inline function 'kotlin.collections.arrayOfUninitializedElements.<anonymous>' call
    var message = 'capacity must be non-negative.';
    throw IllegalArgumentException_init_$Create$_0(toString_1(message));
  }
  // Inline function 'kotlin.js.unsafeCast' call
  // Inline function 'kotlin.arrayOfNulls' call
  // Inline function 'kotlin.js.asDynamic' call
  return fillArrayVal(Array(capacity), null);
}
function resetRange(_this__u8e3s4, fromIndex, toIndex) {
  // Inline function 'kotlin.js.nativeFill' call
  // Inline function 'kotlin.js.asDynamic' call
  _this__u8e3s4.fill(null, fromIndex, toIndex);
}
function copyOfUninitializedElements(_this__u8e3s4, newSize) {
  // Inline function 'kotlin.js.unsafeCast' call
  // Inline function 'kotlin.js.asDynamic' call
  return copyOf_0(_this__u8e3s4, newSize);
}
function Companion_1() {
  Companion_instance_1 = this;
  var tmp = this;
  // Inline function 'kotlin.also' call
  var this_0 = ArrayList_init_$Create$_0(0);
  // Inline function 'kotlin.contracts.contract' call
  // Inline function 'kotlin.collections.Companion.Empty.<anonymous>' call
  this_0.isReadOnly_1 = true;
  tmp.Empty_1 = this_0;
}
var Companion_instance_1;
function Companion_getInstance_1() {
  if (Companion_instance_1 == null)
    new Companion_1();
  return Companion_instance_1;
}
function ArrayList_init_$Init$($this) {
  // Inline function 'kotlin.emptyArray' call
  var tmp$ret$0 = [];
  ArrayList.call($this, tmp$ret$0);
  return $this;
}
function ArrayList_init_$Create$() {
  return ArrayList_init_$Init$(objectCreate(protoOf(ArrayList)));
}
function ArrayList_init_$Init$_0(initialCapacity, $this) {
  // Inline function 'kotlin.emptyArray' call
  var tmp$ret$0 = [];
  ArrayList.call($this, tmp$ret$0);
  // Inline function 'kotlin.require' call
  // Inline function 'kotlin.contracts.contract' call
  if (!(initialCapacity >= 0)) {
    // Inline function 'kotlin.collections.ArrayList.<init>.<anonymous>' call
    var message = 'Negative initial capacity: ' + initialCapacity;
    throw IllegalArgumentException_init_$Create$_0(toString_1(message));
  }
  return $this;
}
function ArrayList_init_$Create$_0(initialCapacity) {
  return ArrayList_init_$Init$_0(initialCapacity, objectCreate(protoOf(ArrayList)));
}
function rangeCheck($this, index) {
  // Inline function 'kotlin.apply' call
  // Inline function 'kotlin.contracts.contract' call
  // Inline function 'kotlin.collections.ArrayList.rangeCheck.<anonymous>' call
  Companion_instance_3.checkElementIndex_s0yg86_k$(index, $this.get_size_woubt6_k$());
  return index;
}
function insertionRangeCheck($this, index) {
  // Inline function 'kotlin.apply' call
  // Inline function 'kotlin.contracts.contract' call
  // Inline function 'kotlin.collections.ArrayList.insertionRangeCheck.<anonymous>' call
  Companion_instance_3.checkPositionIndex_w4k0on_k$(index, $this.get_size_woubt6_k$());
  return index;
}
function ArrayList(array) {
  Companion_getInstance_1();
  AbstractMutableList.call(this);
  this.array_1 = array;
  this.isReadOnly_1 = false;
}
protoOf(ArrayList).get_size_woubt6_k$ = function () {
  return this.array_1.length;
};
protoOf(ArrayList).get_c1px32_k$ = function (index) {
  var tmp = this.array_1[rangeCheck(this, index)];
  return (tmp == null ? true : !(tmp == null)) ? tmp : THROW_CCE();
};
protoOf(ArrayList).add_utx5q5_k$ = function (element) {
  this.checkIsMutable_jn1ih0_k$();
  // Inline function 'kotlin.js.asDynamic' call
  this.array_1.push(element);
  this.modCount_1 = this.modCount_1 + 1 | 0;
  return true;
};
protoOf(ArrayList).add_dl6gt3_k$ = function (index, element) {
  this.checkIsMutable_jn1ih0_k$();
  // Inline function 'kotlin.js.asDynamic' call
  this.array_1.splice(insertionRangeCheck(this, index), 0, element);
  this.modCount_1 = this.modCount_1 + 1 | 0;
};
protoOf(ArrayList).indexOf_si1fv9_k$ = function (element) {
  return indexOf(this.array_1, element);
};
protoOf(ArrayList).toString = function () {
  return arrayToString(this.array_1);
};
protoOf(ArrayList).toArray_jjyjqa_k$ = function () {
  return [].slice.call(this.array_1);
};
protoOf(ArrayList).toArray = function () {
  return this.toArray_jjyjqa_k$();
};
protoOf(ArrayList).checkIsMutable_jn1ih0_k$ = function () {
  if (this.isReadOnly_1)
    throw UnsupportedOperationException_init_$Create$();
};
function HashMap_init_$Init$(internalMap, $this) {
  AbstractMutableMap.call($this);
  HashMap.call($this);
  $this.internalMap_1 = internalMap;
  return $this;
}
function HashMap_init_$Init$_0($this) {
  HashMap_init_$Init$(InternalHashMap_init_$Create$(), $this);
  return $this;
}
function HashMap_init_$Create$() {
  return HashMap_init_$Init$_0(objectCreate(protoOf(HashMap)));
}
function HashMap_init_$Init$_1(initialCapacity, loadFactor, $this) {
  HashMap_init_$Init$(InternalHashMap_init_$Create$_0(initialCapacity, loadFactor), $this);
  return $this;
}
function HashMap_init_$Init$_2(initialCapacity, $this) {
  HashMap_init_$Init$_1(initialCapacity, 1.0, $this);
  return $this;
}
protoOf(HashMap).containsKey_aw81wo_k$ = function (key) {
  return this.internalMap_1.contains_vbgn2f_k$(key);
};
protoOf(HashMap).get_entries_p20ztl_k$ = function () {
  var tmp0_elvis_lhs = this.entriesView_1;
  var tmp;
  if (tmp0_elvis_lhs == null) {
    // Inline function 'kotlin.also' call
    var this_0 = new HashMapEntrySet(this.internalMap_1);
    // Inline function 'kotlin.contracts.contract' call
    // Inline function 'kotlin.collections.HashMap.<get-entries>.<anonymous>' call
    this.entriesView_1 = this_0;
    tmp = this_0;
  } else {
    tmp = tmp0_elvis_lhs;
  }
  return tmp;
};
protoOf(HashMap).get_wei43m_k$ = function (key) {
  return this.internalMap_1.get_wei43m_k$(key);
};
protoOf(HashMap).put_4fpzoq_k$ = function (key, value) {
  return this.internalMap_1.put_4fpzoq_k$(key, value);
};
protoOf(HashMap).get_size_woubt6_k$ = function () {
  return this.internalMap_1.get_size_woubt6_k$();
};
function HashMap() {
  this.entriesView_1 = null;
}
function HashMapEntrySet(backing) {
  HashMapEntrySetBase.call(this, backing);
}
protoOf(HashMapEntrySet).iterator_jk1svi_k$ = function () {
  return this.backing_1.entriesIterator_or017i_k$();
};
function HashMapEntrySetBase(backing) {
  AbstractMutableSet.call(this);
  this.backing_1 = backing;
}
protoOf(HashMapEntrySetBase).get_size_woubt6_k$ = function () {
  return this.backing_1.get_size_woubt6_k$();
};
protoOf(HashMapEntrySetBase).isEmpty_y1axqb_k$ = function () {
  return this.backing_1.get_size_woubt6_k$() === 0;
};
protoOf(HashMapEntrySetBase).contains_pftbw2_k$ = function (element) {
  return this.backing_1.containsEntry_jg6xfi_k$(element);
};
protoOf(HashMapEntrySetBase).contains_aljjnj_k$ = function (element) {
  if (!(!(element == null) ? isInterface(element, Entry) : false))
    return false;
  return this.contains_pftbw2_k$((!(element == null) ? isInterface(element, Entry) : false) ? element : THROW_CCE());
};
protoOf(HashMapEntrySetBase).add_k8z7xs_k$ = function (element) {
  throw UnsupportedOperationException_init_$Create$();
};
protoOf(HashMapEntrySetBase).add_utx5q5_k$ = function (element) {
  return this.add_k8z7xs_k$((!(element == null) ? isInterface(element, Entry) : false) ? element : THROW_CCE());
};
protoOf(HashMapEntrySetBase).containsAll_bwkf3g_k$ = function (elements) {
  return this.backing_1.containsAllEntries_m9iqdx_k$(elements);
};
function computeHashSize($this, capacity) {
  return takeHighestOneBit(imul_0(coerceAtLeast(capacity, 1), 3));
}
function computeShift($this, hashSize) {
  // Inline function 'kotlin.countLeadingZeroBits' call
  return clz32(hashSize) + 1 | 0;
}
function InternalHashMap_init_$Init$($this) {
  InternalHashMap_init_$Init$_0(8, $this);
  return $this;
}
function InternalHashMap_init_$Create$() {
  return InternalHashMap_init_$Init$(objectCreate(protoOf(InternalHashMap)));
}
function InternalHashMap_init_$Init$_0(initialCapacity, $this) {
  InternalHashMap.call($this, arrayOfUninitializedElements(initialCapacity), null, new Int32Array(initialCapacity), new Int32Array(computeHashSize(Companion_instance_2, initialCapacity)), 2, 0);
  return $this;
}
function InternalHashMap_init_$Init$_1(initialCapacity, loadFactor, $this) {
  InternalHashMap_init_$Init$_0(initialCapacity, $this);
  // Inline function 'kotlin.require' call
  // Inline function 'kotlin.contracts.contract' call
  if (!(loadFactor > 0)) {
    // Inline function 'kotlin.collections.InternalHashMap.<init>.<anonymous>' call
    var message = 'Non-positive load factor: ' + loadFactor;
    throw IllegalArgumentException_init_$Create$_0(toString_1(message));
  }
  return $this;
}
function InternalHashMap_init_$Create$_0(initialCapacity, loadFactor) {
  return InternalHashMap_init_$Init$_1(initialCapacity, loadFactor, objectCreate(protoOf(InternalHashMap)));
}
function _get_capacity__a9k9f3($this) {
  return $this.keysArray_1.length;
}
function _get_hashSize__tftcho($this) {
  return $this.hashArray_1.length;
}
function registerModification($this) {
  $this.modCount_1 = $this.modCount_1 + 1 | 0;
}
function ensureExtraCapacity($this, n) {
  if (shouldCompact($this, n)) {
    compact($this, true);
  } else {
    ensureCapacity($this, $this.length_1 + n | 0);
  }
}
function shouldCompact($this, extraCapacity) {
  var spareCapacity = _get_capacity__a9k9f3($this) - $this.length_1 | 0;
  var gaps = $this.length_1 - $this.get_size_woubt6_k$() | 0;
  return spareCapacity < extraCapacity && (gaps + spareCapacity | 0) >= extraCapacity && gaps >= (_get_capacity__a9k9f3($this) / 4 | 0);
}
function ensureCapacity($this, minCapacity) {
  if (minCapacity < 0)
    throw RuntimeException_init_$Create$_0('too many elements');
  if (minCapacity > _get_capacity__a9k9f3($this)) {
    var newSize = Companion_instance_3.newCapacity_k5ozfy_k$(_get_capacity__a9k9f3($this), minCapacity);
    $this.keysArray_1 = copyOfUninitializedElements($this.keysArray_1, newSize);
    var tmp = $this;
    var tmp0_safe_receiver = $this.valuesArray_1;
    tmp.valuesArray_1 = tmp0_safe_receiver == null ? null : copyOfUninitializedElements(tmp0_safe_receiver, newSize);
    $this.presenceArray_1 = copyOf($this.presenceArray_1, newSize);
    var newHashSize = computeHashSize(Companion_instance_2, newSize);
    if (newHashSize > _get_hashSize__tftcho($this)) {
      rehash($this, newHashSize);
    }
  }
}
function allocateValuesArray($this) {
  var curValuesArray = $this.valuesArray_1;
  if (!(curValuesArray == null))
    return curValuesArray;
  var newValuesArray = arrayOfUninitializedElements(_get_capacity__a9k9f3($this));
  $this.valuesArray_1 = newValuesArray;
  return newValuesArray;
}
function hash($this, key) {
  return key == null ? 0 : imul_0(hashCode(key), -1640531527) >>> $this.hashShift_1 | 0;
}
function compact($this, updateHashArray) {
  var i = 0;
  var j = 0;
  var valuesArray = $this.valuesArray_1;
  while (i < $this.length_1) {
    var hash = $this.presenceArray_1[i];
    if (hash >= 0) {
      $this.keysArray_1[j] = $this.keysArray_1[i];
      if (!(valuesArray == null)) {
        valuesArray[j] = valuesArray[i];
      }
      if (updateHashArray) {
        $this.presenceArray_1[j] = hash;
        $this.hashArray_1[hash] = j + 1 | 0;
      }
      j = j + 1 | 0;
    }
    i = i + 1 | 0;
  }
  resetRange($this.keysArray_1, j, $this.length_1);
  if (valuesArray == null)
    null;
  else {
    resetRange(valuesArray, j, $this.length_1);
  }
  $this.length_1 = j;
}
function rehash($this, newHashSize) {
  registerModification($this);
  if ($this.length_1 > $this._size_1) {
    compact($this, false);
  }
  $this.hashArray_1 = new Int32Array(newHashSize);
  $this.hashShift_1 = computeShift(Companion_instance_2, newHashSize);
  var i = 0;
  while (i < $this.length_1) {
    var tmp0 = i;
    i = tmp0 + 1 | 0;
    if (!putRehash($this, tmp0)) {
      throw IllegalStateException_init_$Create$_0('This cannot happen with fixed magic multiplier and grow-only hash array. Have object hashCodes changed?');
    }
  }
}
function putRehash($this, i) {
  var hash_0 = hash($this, $this.keysArray_1[i]);
  var probesLeft = $this.maxProbeDistance_1;
  while (true) {
    var index = $this.hashArray_1[hash_0];
    if (index === 0) {
      $this.hashArray_1[hash_0] = i + 1 | 0;
      $this.presenceArray_1[i] = hash_0;
      return true;
    }
    probesLeft = probesLeft - 1 | 0;
    if (probesLeft < 0)
      return false;
    var tmp0 = hash_0;
    hash_0 = tmp0 - 1 | 0;
    if (tmp0 === 0)
      hash_0 = _get_hashSize__tftcho($this) - 1 | 0;
  }
}
function findKey($this, key) {
  var hash_0 = hash($this, key);
  var probesLeft = $this.maxProbeDistance_1;
  while (true) {
    var index = $this.hashArray_1[hash_0];
    if (index === 0)
      return -1;
    if (index > 0 && equals($this.keysArray_1[index - 1 | 0], key))
      return index - 1 | 0;
    probesLeft = probesLeft - 1 | 0;
    if (probesLeft < 0)
      return -1;
    var tmp0 = hash_0;
    hash_0 = tmp0 - 1 | 0;
    if (tmp0 === 0)
      hash_0 = _get_hashSize__tftcho($this) - 1 | 0;
  }
}
function addKey($this, key) {
  $this.checkIsMutable_h5js84_k$();
  retry: while (true) {
    var hash_0 = hash($this, key);
    var tentativeMaxProbeDistance = coerceAtMost_0(imul_0($this.maxProbeDistance_1, 2), _get_hashSize__tftcho($this) / 2 | 0);
    var probeDistance = 0;
    while (true) {
      var index = $this.hashArray_1[hash_0];
      if (index <= 0) {
        if ($this.length_1 >= _get_capacity__a9k9f3($this)) {
          ensureExtraCapacity($this, 1);
          continue retry;
        }
        var tmp1 = $this.length_1;
        $this.length_1 = tmp1 + 1 | 0;
        var putIndex = tmp1;
        $this.keysArray_1[putIndex] = key;
        $this.presenceArray_1[putIndex] = hash_0;
        $this.hashArray_1[hash_0] = putIndex + 1 | 0;
        $this._size_1 = $this._size_1 + 1 | 0;
        registerModification($this);
        if (probeDistance > $this.maxProbeDistance_1)
          $this.maxProbeDistance_1 = probeDistance;
        return putIndex;
      }
      if (equals($this.keysArray_1[index - 1 | 0], key)) {
        return -index | 0;
      }
      probeDistance = probeDistance + 1 | 0;
      if (probeDistance > tentativeMaxProbeDistance) {
        rehash($this, imul_0(_get_hashSize__tftcho($this), 2));
        continue retry;
      }
      var tmp4 = hash_0;
      hash_0 = tmp4 - 1 | 0;
      if (tmp4 === 0)
        hash_0 = _get_hashSize__tftcho($this) - 1 | 0;
    }
  }
}
function contentEquals($this, other) {
  return $this._size_1 === other.get_size_woubt6_k$() && $this.containsAllEntries_m9iqdx_k$(other.get_entries_p20ztl_k$());
}
function Companion_2() {
  this.MAGIC_1 = -1640531527;
  this.INITIAL_CAPACITY_1 = 8;
  this.INITIAL_MAX_PROBE_DISTANCE_1 = 2;
  this.TOMBSTONE_1 = -1;
}
var Companion_instance_2;
function Companion_getInstance_2() {
  return Companion_instance_2;
}
function Itr(map) {
  this.map_1 = map;
  this.index_1 = 0;
  this.lastIndex_1 = -1;
  this.expectedModCount_1 = this.map_1.modCount_1;
  this.initNext_evzkid_k$();
}
protoOf(Itr).initNext_evzkid_k$ = function () {
  while (this.index_1 < this.map_1.length_1 && this.map_1.presenceArray_1[this.index_1] < 0) {
    this.index_1 = this.index_1 + 1 | 0;
  }
};
protoOf(Itr).hasNext_bitz1p_k$ = function () {
  return this.index_1 < this.map_1.length_1;
};
protoOf(Itr).checkForComodification_o4dljl_k$ = function () {
  if (!(this.map_1.modCount_1 === this.expectedModCount_1))
    throw ConcurrentModificationException_init_$Create$();
};
function EntriesItr(map) {
  Itr.call(this, map);
}
protoOf(EntriesItr).next_20eer_k$ = function () {
  this.checkForComodification_o4dljl_k$();
  if (this.index_1 >= this.map_1.length_1)
    throw NoSuchElementException_init_$Create$();
  var tmp = this;
  var tmp1 = this.index_1;
  this.index_1 = tmp1 + 1 | 0;
  tmp.lastIndex_1 = tmp1;
  var result = new EntryRef(this.map_1, this.lastIndex_1);
  this.initNext_evzkid_k$();
  return result;
};
protoOf(EntriesItr).nextHashCode_b13whm_k$ = function () {
  if (this.index_1 >= this.map_1.length_1)
    throw NoSuchElementException_init_$Create$();
  var tmp = this;
  var tmp1 = this.index_1;
  this.index_1 = tmp1 + 1 | 0;
  tmp.lastIndex_1 = tmp1;
  // Inline function 'kotlin.hashCode' call
  var tmp0_safe_receiver = this.map_1.keysArray_1[this.lastIndex_1];
  var tmp1_elvis_lhs = tmp0_safe_receiver == null ? null : hashCode(tmp0_safe_receiver);
  var tmp_0 = tmp1_elvis_lhs == null ? 0 : tmp1_elvis_lhs;
  // Inline function 'kotlin.hashCode' call
  var tmp0_safe_receiver_0 = ensureNotNull(this.map_1.valuesArray_1)[this.lastIndex_1];
  var tmp1_elvis_lhs_0 = tmp0_safe_receiver_0 == null ? null : hashCode(tmp0_safe_receiver_0);
  var result = tmp_0 ^ (tmp1_elvis_lhs_0 == null ? 0 : tmp1_elvis_lhs_0);
  this.initNext_evzkid_k$();
  return result;
};
protoOf(EntriesItr).nextAppendString_konuli_k$ = function (sb) {
  if (this.index_1 >= this.map_1.length_1)
    throw NoSuchElementException_init_$Create$();
  var tmp = this;
  var tmp1 = this.index_1;
  this.index_1 = tmp1 + 1 | 0;
  tmp.lastIndex_1 = tmp1;
  var key = this.map_1.keysArray_1[this.lastIndex_1];
  if (equals(key, this.map_1)) {
    sb.append_22ad7x_k$('(this Map)');
  } else {
    sb.append_t8pm91_k$(key);
  }
  sb.append_t84oo1_k$(_Char___init__impl__6a9atx(61));
  var value = ensureNotNull(this.map_1.valuesArray_1)[this.lastIndex_1];
  if (equals(value, this.map_1)) {
    sb.append_22ad7x_k$('(this Map)');
  } else {
    sb.append_t8pm91_k$(value);
  }
  this.initNext_evzkid_k$();
};
function EntryRef(map, index) {
  this.map_1 = map;
  this.index_1 = index;
}
protoOf(EntryRef).get_key_18j28a_k$ = function () {
  return this.map_1.keysArray_1[this.index_1];
};
protoOf(EntryRef).get_value_j01efc_k$ = function () {
  return ensureNotNull(this.map_1.valuesArray_1)[this.index_1];
};
protoOf(EntryRef).equals = function (other) {
  var tmp;
  var tmp_0;
  if (!(other == null) ? isInterface(other, Entry) : false) {
    tmp_0 = equals(other.get_key_18j28a_k$(), this.get_key_18j28a_k$());
  } else {
    tmp_0 = false;
  }
  if (tmp_0) {
    tmp = equals(other.get_value_j01efc_k$(), this.get_value_j01efc_k$());
  } else {
    tmp = false;
  }
  return tmp;
};
protoOf(EntryRef).hashCode = function () {
  // Inline function 'kotlin.hashCode' call
  var tmp0_safe_receiver = this.get_key_18j28a_k$();
  var tmp1_elvis_lhs = tmp0_safe_receiver == null ? null : hashCode(tmp0_safe_receiver);
  var tmp = tmp1_elvis_lhs == null ? 0 : tmp1_elvis_lhs;
  // Inline function 'kotlin.hashCode' call
  var tmp0_safe_receiver_0 = this.get_value_j01efc_k$();
  var tmp1_elvis_lhs_0 = tmp0_safe_receiver_0 == null ? null : hashCode(tmp0_safe_receiver_0);
  return tmp ^ (tmp1_elvis_lhs_0 == null ? 0 : tmp1_elvis_lhs_0);
};
protoOf(EntryRef).toString = function () {
  return toString_0(this.get_key_18j28a_k$()) + '=' + toString_0(this.get_value_j01efc_k$());
};
function InternalHashMap(keysArray, valuesArray, presenceArray, hashArray, maxProbeDistance, length) {
  this.keysArray_1 = keysArray;
  this.valuesArray_1 = valuesArray;
  this.presenceArray_1 = presenceArray;
  this.hashArray_1 = hashArray;
  this.maxProbeDistance_1 = maxProbeDistance;
  this.length_1 = length;
  this.hashShift_1 = computeShift(Companion_instance_2, _get_hashSize__tftcho(this));
  this.modCount_1 = 0;
  this._size_1 = 0;
  this.isReadOnly_1 = false;
}
protoOf(InternalHashMap).get_size_woubt6_k$ = function () {
  return this._size_1;
};
protoOf(InternalHashMap).get_wei43m_k$ = function (key) {
  var index = findKey(this, key);
  if (index < 0)
    return null;
  return ensureNotNull(this.valuesArray_1)[index];
};
protoOf(InternalHashMap).contains_vbgn2f_k$ = function (key) {
  return findKey(this, key) >= 0;
};
protoOf(InternalHashMap).put_4fpzoq_k$ = function (key, value) {
  var index = addKey(this, key);
  var valuesArray = allocateValuesArray(this);
  if (index < 0) {
    var oldValue = valuesArray[(-index | 0) - 1 | 0];
    valuesArray[(-index | 0) - 1 | 0] = value;
    return oldValue;
  } else {
    valuesArray[index] = value;
    return null;
  }
};
protoOf(InternalHashMap).equals = function (other) {
  var tmp;
  if (other === this) {
    tmp = true;
  } else {
    var tmp_0;
    if (!(other == null) ? isInterface(other, KtMap) : false) {
      tmp_0 = contentEquals(this, other);
    } else {
      tmp_0 = false;
    }
    tmp = tmp_0;
  }
  return tmp;
};
protoOf(InternalHashMap).hashCode = function () {
  var result = 0;
  var it = this.entriesIterator_or017i_k$();
  while (it.hasNext_bitz1p_k$()) {
    result = result + it.nextHashCode_b13whm_k$() | 0;
  }
  return result;
};
protoOf(InternalHashMap).toString = function () {
  var sb = StringBuilder_init_$Create$(2 + imul_0(this._size_1, 3) | 0);
  sb.append_22ad7x_k$('{');
  var i = 0;
  var it = this.entriesIterator_or017i_k$();
  while (it.hasNext_bitz1p_k$()) {
    if (i > 0) {
      sb.append_22ad7x_k$(', ');
    }
    it.nextAppendString_konuli_k$(sb);
    i = i + 1 | 0;
  }
  sb.append_22ad7x_k$('}');
  return sb.toString();
};
protoOf(InternalHashMap).checkIsMutable_h5js84_k$ = function () {
  if (this.isReadOnly_1)
    throw UnsupportedOperationException_init_$Create$();
};
protoOf(InternalHashMap).containsEntry_jg6xfi_k$ = function (entry) {
  var index = findKey(this, entry.get_key_18j28a_k$());
  if (index < 0)
    return false;
  return equals(ensureNotNull(this.valuesArray_1)[index], entry.get_value_j01efc_k$());
};
protoOf(InternalHashMap).containsOtherEntry_yvdc55_k$ = function (entry) {
  return this.containsEntry_jg6xfi_k$(isInterface(entry, Entry) ? entry : THROW_CCE());
};
protoOf(InternalHashMap).entriesIterator_or017i_k$ = function () {
  return new EntriesItr(this);
};
function InternalMap() {
}
function LinkedHashMap_init_$Init$($this) {
  HashMap_init_$Init$_0($this);
  LinkedHashMap.call($this);
  return $this;
}
function LinkedHashMap_init_$Create$() {
  return LinkedHashMap_init_$Init$(objectCreate(protoOf(LinkedHashMap)));
}
function LinkedHashMap_init_$Init$_0(initialCapacity, $this) {
  HashMap_init_$Init$_2(initialCapacity, $this);
  LinkedHashMap.call($this);
  return $this;
}
function LinkedHashMap_init_$Create$_0(initialCapacity) {
  return LinkedHashMap_init_$Init$_0(initialCapacity, objectCreate(protoOf(LinkedHashMap)));
}
function LinkedHashMap() {
}
function Exception_init_$Init$($this) {
  extendThrowable($this);
  Exception.call($this);
  return $this;
}
function Exception_init_$Create$() {
  var tmp = Exception_init_$Init$(objectCreate(protoOf(Exception)));
  captureStack(tmp, Exception_init_$Create$);
  return tmp;
}
function Exception_init_$Init$_0(message, $this) {
  extendThrowable($this, message);
  Exception.call($this);
  return $this;
}
function Exception_init_$Create$_0(message) {
  var tmp = Exception_init_$Init$_0(message, objectCreate(protoOf(Exception)));
  captureStack(tmp, Exception_init_$Create$_0);
  return tmp;
}
function Exception() {
  captureStack(this, Exception);
}
function IllegalArgumentException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  IllegalArgumentException.call($this);
  return $this;
}
function IllegalArgumentException_init_$Create$() {
  var tmp = IllegalArgumentException_init_$Init$(objectCreate(protoOf(IllegalArgumentException)));
  captureStack(tmp, IllegalArgumentException_init_$Create$);
  return tmp;
}
function IllegalArgumentException_init_$Init$_0(message, $this) {
  RuntimeException_init_$Init$_0(message, $this);
  IllegalArgumentException.call($this);
  return $this;
}
function IllegalArgumentException_init_$Create$_0(message) {
  var tmp = IllegalArgumentException_init_$Init$_0(message, objectCreate(protoOf(IllegalArgumentException)));
  captureStack(tmp, IllegalArgumentException_init_$Create$_0);
  return tmp;
}
function IllegalArgumentException() {
  captureStack(this, IllegalArgumentException);
}
function IndexOutOfBoundsException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  IndexOutOfBoundsException.call($this);
  return $this;
}
function IndexOutOfBoundsException_init_$Create$() {
  var tmp = IndexOutOfBoundsException_init_$Init$(objectCreate(protoOf(IndexOutOfBoundsException)));
  captureStack(tmp, IndexOutOfBoundsException_init_$Create$);
  return tmp;
}
function IndexOutOfBoundsException_init_$Init$_0(message, $this) {
  RuntimeException_init_$Init$_0(message, $this);
  IndexOutOfBoundsException.call($this);
  return $this;
}
function IndexOutOfBoundsException_init_$Create$_0(message) {
  var tmp = IndexOutOfBoundsException_init_$Init$_0(message, objectCreate(protoOf(IndexOutOfBoundsException)));
  captureStack(tmp, IndexOutOfBoundsException_init_$Create$_0);
  return tmp;
}
function IndexOutOfBoundsException() {
  captureStack(this, IndexOutOfBoundsException);
}
function IllegalStateException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  IllegalStateException.call($this);
  return $this;
}
function IllegalStateException_init_$Create$() {
  var tmp = IllegalStateException_init_$Init$(objectCreate(protoOf(IllegalStateException)));
  captureStack(tmp, IllegalStateException_init_$Create$);
  return tmp;
}
function IllegalStateException_init_$Init$_0(message, $this) {
  RuntimeException_init_$Init$_0(message, $this);
  IllegalStateException.call($this);
  return $this;
}
function IllegalStateException_init_$Create$_0(message) {
  var tmp = IllegalStateException_init_$Init$_0(message, objectCreate(protoOf(IllegalStateException)));
  captureStack(tmp, IllegalStateException_init_$Create$_0);
  return tmp;
}
function IllegalStateException() {
  captureStack(this, IllegalStateException);
}
function UnsupportedOperationException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  UnsupportedOperationException.call($this);
  return $this;
}
function UnsupportedOperationException_init_$Create$() {
  var tmp = UnsupportedOperationException_init_$Init$(objectCreate(protoOf(UnsupportedOperationException)));
  captureStack(tmp, UnsupportedOperationException_init_$Create$);
  return tmp;
}
function UnsupportedOperationException() {
  captureStack(this, UnsupportedOperationException);
}
function RuntimeException_init_$Init$($this) {
  Exception_init_$Init$($this);
  RuntimeException.call($this);
  return $this;
}
function RuntimeException_init_$Create$() {
  var tmp = RuntimeException_init_$Init$(objectCreate(protoOf(RuntimeException)));
  captureStack(tmp, RuntimeException_init_$Create$);
  return tmp;
}
function RuntimeException_init_$Init$_0(message, $this) {
  Exception_init_$Init$_0(message, $this);
  RuntimeException.call($this);
  return $this;
}
function RuntimeException_init_$Create$_0(message) {
  var tmp = RuntimeException_init_$Init$_0(message, objectCreate(protoOf(RuntimeException)));
  captureStack(tmp, RuntimeException_init_$Create$_0);
  return tmp;
}
function RuntimeException() {
  captureStack(this, RuntimeException);
}
function NoSuchElementException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  NoSuchElementException.call($this);
  return $this;
}
function NoSuchElementException_init_$Create$() {
  var tmp = NoSuchElementException_init_$Init$(objectCreate(protoOf(NoSuchElementException)));
  captureStack(tmp, NoSuchElementException_init_$Create$);
  return tmp;
}
function NoSuchElementException() {
  captureStack(this, NoSuchElementException);
}
function ConcurrentModificationException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  ConcurrentModificationException.call($this);
  return $this;
}
function ConcurrentModificationException_init_$Create$() {
  var tmp = ConcurrentModificationException_init_$Init$(objectCreate(protoOf(ConcurrentModificationException)));
  captureStack(tmp, ConcurrentModificationException_init_$Create$);
  return tmp;
}
function ConcurrentModificationException() {
  captureStack(this, ConcurrentModificationException);
}
function NullPointerException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  NullPointerException.call($this);
  return $this;
}
function NullPointerException_init_$Create$() {
  var tmp = NullPointerException_init_$Init$(objectCreate(protoOf(NullPointerException)));
  captureStack(tmp, NullPointerException_init_$Create$);
  return tmp;
}
function NullPointerException() {
  captureStack(this, NullPointerException);
}
function ClassCastException_init_$Init$($this) {
  RuntimeException_init_$Init$($this);
  ClassCastException.call($this);
  return $this;
}
function ClassCastException_init_$Create$() {
  var tmp = ClassCastException_init_$Init$(objectCreate(protoOf(ClassCastException)));
  captureStack(tmp, ClassCastException_init_$Create$);
  return tmp;
}
function ClassCastException() {
  captureStack(this, ClassCastException);
}
function fillFrom(src, dst) {
  var srcLen = src.length;
  var dstLen = dst.length;
  var index = 0;
  // Inline function 'kotlin.js.unsafeCast' call
  var arr = dst;
  while (index < srcLen && index < dstLen) {
    var tmp = index;
    var tmp0 = index;
    index = tmp0 + 1 | 0;
    arr[tmp] = src[tmp0];
  }
  return dst;
}
function arrayCopyResize(source, newSize, defaultValue) {
  // Inline function 'kotlin.js.unsafeCast' call
  var result = source.slice(0, newSize);
  // Inline function 'kotlin.copyArrayType' call
  if (source.$type$ !== undefined) {
    result.$type$ = source.$type$;
  }
  var index = source.length;
  if (newSize > index) {
    // Inline function 'kotlin.js.asDynamic' call
    result.length = newSize;
    while (index < newSize) {
      var tmp0 = index;
      index = tmp0 + 1 | 0;
      result[tmp0] = defaultValue;
    }
  }
  return result;
}
function StringBuilder_init_$Init$(capacity, $this) {
  StringBuilder_init_$Init$_0($this);
  return $this;
}
function StringBuilder_init_$Create$(capacity) {
  return StringBuilder_init_$Init$(capacity, objectCreate(protoOf(StringBuilder)));
}
function StringBuilder_init_$Init$_0($this) {
  StringBuilder.call($this, '');
  return $this;
}
function StringBuilder_init_$Create$_0() {
  return StringBuilder_init_$Init$_0(objectCreate(protoOf(StringBuilder)));
}
function StringBuilder(content) {
  this.string_1 = !(content === undefined) ? content : '';
}
protoOf(StringBuilder).append_t84oo1_k$ = function (value) {
  this.string_1 = this.string_1 + toString(value);
  return this;
};
protoOf(StringBuilder).append_jgojdo_k$ = function (value) {
  this.string_1 = this.string_1 + toString_0(value);
  return this;
};
protoOf(StringBuilder).append_t8pm91_k$ = function (value) {
  this.string_1 = this.string_1 + toString_0(value);
  return this;
};
protoOf(StringBuilder).append_22ad7x_k$ = function (value) {
  var tmp = this;
  var tmp_0 = this.string_1;
  tmp.string_1 = tmp_0 + (value == null ? 'null' : value);
  return this;
};
protoOf(StringBuilder).toString = function () {
  return this.string_1;
};
function AbstractCollection$toString$lambda(this$0) {
  return function (it) {
    return it === this$0 ? '(this Collection)' : toString_0(it);
  };
}
function AbstractCollection() {
}
protoOf(AbstractCollection).contains_aljjnj_k$ = function (element) {
  var tmp$ret$0;
  $l$block_0: {
    // Inline function 'kotlin.collections.any' call
    var tmp;
    if (isInterface(this, Collection)) {
      tmp = this.isEmpty_y1axqb_k$();
    } else {
      tmp = false;
    }
    if (tmp) {
      tmp$ret$0 = false;
      break $l$block_0;
    }
    var tmp0_iterator = this.iterator_jk1svi_k$();
    while (tmp0_iterator.hasNext_bitz1p_k$()) {
      var element_0 = tmp0_iterator.next_20eer_k$();
      // Inline function 'kotlin.collections.AbstractCollection.contains.<anonymous>' call
      if (equals(element_0, element)) {
        tmp$ret$0 = true;
        break $l$block_0;
      }
    }
    tmp$ret$0 = false;
  }
  return tmp$ret$0;
};
protoOf(AbstractCollection).containsAll_bwkf3g_k$ = function (elements) {
  var tmp$ret$0;
  $l$block_0: {
    // Inline function 'kotlin.collections.all' call
    var tmp;
    if (isInterface(elements, Collection)) {
      tmp = elements.isEmpty_y1axqb_k$();
    } else {
      tmp = false;
    }
    if (tmp) {
      tmp$ret$0 = true;
      break $l$block_0;
    }
    var tmp0_iterator = elements.iterator_jk1svi_k$();
    while (tmp0_iterator.hasNext_bitz1p_k$()) {
      var element = tmp0_iterator.next_20eer_k$();
      // Inline function 'kotlin.collections.AbstractCollection.containsAll.<anonymous>' call
      if (!this.contains_aljjnj_k$(element)) {
        tmp$ret$0 = false;
        break $l$block_0;
      }
    }
    tmp$ret$0 = true;
  }
  return tmp$ret$0;
};
protoOf(AbstractCollection).isEmpty_y1axqb_k$ = function () {
  return this.get_size_woubt6_k$() === 0;
};
protoOf(AbstractCollection).toString = function () {
  return joinToString_0(this, ', ', '[', ']', VOID, VOID, AbstractCollection$toString$lambda(this));
};
protoOf(AbstractCollection).toArray = function () {
  return collectionToArray(this);
};
function IteratorImpl_0($outer) {
  this.$this_1 = $outer;
  this.index_1 = 0;
}
protoOf(IteratorImpl_0).hasNext_bitz1p_k$ = function () {
  return this.index_1 < this.$this_1.get_size_woubt6_k$();
};
protoOf(IteratorImpl_0).next_20eer_k$ = function () {
  if (!this.hasNext_bitz1p_k$())
    throw NoSuchElementException_init_$Create$();
  var tmp1 = this.index_1;
  this.index_1 = tmp1 + 1 | 0;
  return this.$this_1.get_c1px32_k$(tmp1);
};
function Companion_3() {
  this.maxArraySize_1 = 2147483639;
}
protoOf(Companion_3).checkElementIndex_s0yg86_k$ = function (index, size) {
  if (index < 0 || index >= size) {
    throw IndexOutOfBoundsException_init_$Create$_0('index: ' + index + ', size: ' + size);
  }
};
protoOf(Companion_3).checkPositionIndex_w4k0on_k$ = function (index, size) {
  if (index < 0 || index > size) {
    throw IndexOutOfBoundsException_init_$Create$_0('index: ' + index + ', size: ' + size);
  }
};
protoOf(Companion_3).newCapacity_k5ozfy_k$ = function (oldCapacity, minCapacity) {
  var newCapacity = oldCapacity + (oldCapacity >> 1) | 0;
  if ((newCapacity - minCapacity | 0) < 0)
    newCapacity = minCapacity;
  if ((newCapacity - 2147483639 | 0) > 0)
    newCapacity = minCapacity > 2147483639 ? 2147483647 : 2147483639;
  return newCapacity;
};
protoOf(Companion_3).orderedHashCode_srkix_k$ = function (c) {
  var hashCode_0 = 1;
  var tmp0_iterator = c.iterator_jk1svi_k$();
  while (tmp0_iterator.hasNext_bitz1p_k$()) {
    var e = tmp0_iterator.next_20eer_k$();
    var tmp = imul_0(31, hashCode_0);
    var tmp2_elvis_lhs = e == null ? null : hashCode(e);
    hashCode_0 = tmp + (tmp2_elvis_lhs == null ? 0 : tmp2_elvis_lhs) | 0;
  }
  return hashCode_0;
};
protoOf(Companion_3).orderedEquals_jt170c_k$ = function (c, other) {
  if (!(c.get_size_woubt6_k$() === other.get_size_woubt6_k$()))
    return false;
  var otherIterator = other.iterator_jk1svi_k$();
  var tmp0_iterator = c.iterator_jk1svi_k$();
  while (tmp0_iterator.hasNext_bitz1p_k$()) {
    var elem = tmp0_iterator.next_20eer_k$();
    var elemOther = otherIterator.next_20eer_k$();
    if (!equals(elem, elemOther)) {
      return false;
    }
  }
  return true;
};
var Companion_instance_3;
function Companion_getInstance_3() {
  return Companion_instance_3;
}
function AbstractList() {
  AbstractCollection.call(this);
}
protoOf(AbstractList).iterator_jk1svi_k$ = function () {
  return new IteratorImpl_0(this);
};
protoOf(AbstractList).equals = function (other) {
  if (other === this)
    return true;
  if (!(!(other == null) ? isInterface(other, KtList) : false))
    return false;
  return Companion_instance_3.orderedEquals_jt170c_k$(this, other);
};
protoOf(AbstractList).hashCode = function () {
  return Companion_instance_3.orderedHashCode_srkix_k$(this);
};
function toString_2($this, o) {
  return o === $this ? '(this Map)' : toString_0(o);
}
function implFindEntry($this, key) {
  var tmp$ret$1;
  $l$block: {
    // Inline function 'kotlin.collections.firstOrNull' call
    var tmp0_iterator = $this.get_entries_p20ztl_k$().iterator_jk1svi_k$();
    while (tmp0_iterator.hasNext_bitz1p_k$()) {
      var element = tmp0_iterator.next_20eer_k$();
      // Inline function 'kotlin.collections.AbstractMap.implFindEntry.<anonymous>' call
      if (equals(element.get_key_18j28a_k$(), key)) {
        tmp$ret$1 = element;
        break $l$block;
      }
    }
    tmp$ret$1 = null;
  }
  return tmp$ret$1;
}
function Companion_4() {
}
var Companion_instance_4;
function Companion_getInstance_4() {
  return Companion_instance_4;
}
function AbstractMap$toString$lambda(this$0) {
  return function (it) {
    return this$0.toString_shrnxz_k$(it);
  };
}
function AbstractMap() {
  this._keys_1 = null;
  this._values_1 = null;
}
protoOf(AbstractMap).containsKey_aw81wo_k$ = function (key) {
  return !(implFindEntry(this, key) == null);
};
protoOf(AbstractMap).containsEntry_50dpfo_k$ = function (entry) {
  if (!(!(entry == null) ? isInterface(entry, Entry) : false))
    return false;
  var key = entry.get_key_18j28a_k$();
  var value = entry.get_value_j01efc_k$();
  // Inline function 'kotlin.collections.get' call
  var ourValue = (isInterface(this, KtMap) ? this : THROW_CCE()).get_wei43m_k$(key);
  if (!equals(value, ourValue)) {
    return false;
  }
  var tmp;
  if (ourValue == null) {
    // Inline function 'kotlin.collections.containsKey' call
    tmp = !(isInterface(this, KtMap) ? this : THROW_CCE()).containsKey_aw81wo_k$(key);
  } else {
    tmp = false;
  }
  if (tmp) {
    return false;
  }
  return true;
};
protoOf(AbstractMap).equals = function (other) {
  if (other === this)
    return true;
  if (!(!(other == null) ? isInterface(other, KtMap) : false))
    return false;
  if (!(this.get_size_woubt6_k$() === other.get_size_woubt6_k$()))
    return false;
  var tmp$ret$0;
  $l$block_0: {
    // Inline function 'kotlin.collections.all' call
    var this_0 = other.get_entries_p20ztl_k$();
    var tmp;
    if (isInterface(this_0, Collection)) {
      tmp = this_0.isEmpty_y1axqb_k$();
    } else {
      tmp = false;
    }
    if (tmp) {
      tmp$ret$0 = true;
      break $l$block_0;
    }
    var tmp0_iterator = this_0.iterator_jk1svi_k$();
    while (tmp0_iterator.hasNext_bitz1p_k$()) {
      var element = tmp0_iterator.next_20eer_k$();
      // Inline function 'kotlin.collections.AbstractMap.equals.<anonymous>' call
      if (!this.containsEntry_50dpfo_k$(element)) {
        tmp$ret$0 = false;
        break $l$block_0;
      }
    }
    tmp$ret$0 = true;
  }
  return tmp$ret$0;
};
protoOf(AbstractMap).get_wei43m_k$ = function (key) {
  var tmp0_safe_receiver = implFindEntry(this, key);
  return tmp0_safe_receiver == null ? null : tmp0_safe_receiver.get_value_j01efc_k$();
};
protoOf(AbstractMap).hashCode = function () {
  return hashCode(this.get_entries_p20ztl_k$());
};
protoOf(AbstractMap).isEmpty_y1axqb_k$ = function () {
  return this.get_size_woubt6_k$() === 0;
};
protoOf(AbstractMap).get_size_woubt6_k$ = function () {
  return this.get_entries_p20ztl_k$().get_size_woubt6_k$();
};
protoOf(AbstractMap).toString = function () {
  var tmp = this.get_entries_p20ztl_k$();
  return joinToString_0(tmp, ', ', '{', '}', VOID, VOID, AbstractMap$toString$lambda(this));
};
protoOf(AbstractMap).toString_shrnxz_k$ = function (entry) {
  return toString_2(this, entry.get_key_18j28a_k$()) + '=' + toString_2(this, entry.get_value_j01efc_k$());
};
function Companion_5() {
}
protoOf(Companion_5).unorderedHashCode_8c2ypq_k$ = function (c) {
  var hashCode_0 = 0;
  var tmp0_iterator = c.iterator_jk1svi_k$();
  while (tmp0_iterator.hasNext_bitz1p_k$()) {
    var element = tmp0_iterator.next_20eer_k$();
    var tmp = hashCode_0;
    var tmp2_elvis_lhs = element == null ? null : hashCode(element);
    hashCode_0 = tmp + (tmp2_elvis_lhs == null ? 0 : tmp2_elvis_lhs) | 0;
  }
  return hashCode_0;
};
protoOf(Companion_5).setEquals_mjzluv_k$ = function (c, other) {
  if (!(c.get_size_woubt6_k$() === other.get_size_woubt6_k$()))
    return false;
  // Inline function 'kotlin.collections.containsAll' call
  return c.containsAll_bwkf3g_k$(other);
};
var Companion_instance_5;
function Companion_getInstance_5() {
  return Companion_instance_5;
}
function collectionToArrayCommonImpl(collection) {
  if (collection.isEmpty_y1axqb_k$()) {
    // Inline function 'kotlin.emptyArray' call
    return [];
  }
  // Inline function 'kotlin.arrayOfNulls' call
  var size = collection.get_size_woubt6_k$();
  var destination = fillArrayVal(Array(size), null);
  var iterator = collection.iterator_jk1svi_k$();
  var index = 0;
  while (iterator.hasNext_bitz1p_k$()) {
    var tmp0 = index;
    index = tmp0 + 1 | 0;
    destination[tmp0] = iterator.next_20eer_k$();
  }
  return destination;
}
function EmptyIterator() {
}
protoOf(EmptyIterator).hasNext_bitz1p_k$ = function () {
  return false;
};
protoOf(EmptyIterator).next_20eer_k$ = function () {
  throw NoSuchElementException_init_$Create$();
};
var EmptyIterator_instance;
function EmptyIterator_getInstance() {
  return EmptyIterator_instance;
}
function collectionSizeOrDefault(_this__u8e3s4, default_0) {
  var tmp;
  if (isInterface(_this__u8e3s4, Collection)) {
    tmp = _this__u8e3s4.get_size_woubt6_k$();
  } else {
    tmp = default_0;
  }
  return tmp;
}
function emptyMap() {
  var tmp = EmptyMap_getInstance();
  return isInterface(tmp, KtMap) ? tmp : THROW_CCE();
}
function EmptyMap() {
  EmptyMap_instance = this;
  this.serialVersionUID_1 = new Long(-888910638, 1920087921);
}
protoOf(EmptyMap).equals = function (other) {
  var tmp;
  if (!(other == null) ? isInterface(other, KtMap) : false) {
    tmp = other.isEmpty_y1axqb_k$();
  } else {
    tmp = false;
  }
  return tmp;
};
protoOf(EmptyMap).hashCode = function () {
  return 0;
};
protoOf(EmptyMap).toString = function () {
  return '{}';
};
protoOf(EmptyMap).get_size_woubt6_k$ = function () {
  return 0;
};
protoOf(EmptyMap).isEmpty_y1axqb_k$ = function () {
  return true;
};
protoOf(EmptyMap).containsKey_v2r3nj_k$ = function (key) {
  return false;
};
protoOf(EmptyMap).containsKey_aw81wo_k$ = function (key) {
  if (!(key == null ? true : !(key == null)))
    return false;
  return this.containsKey_v2r3nj_k$((key == null ? true : !(key == null)) ? key : THROW_CCE());
};
protoOf(EmptyMap).get_eccq09_k$ = function (key) {
  return null;
};
protoOf(EmptyMap).get_wei43m_k$ = function (key) {
  if (!(key == null ? true : !(key == null)))
    return null;
  return this.get_eccq09_k$((key == null ? true : !(key == null)) ? key : THROW_CCE());
};
protoOf(EmptyMap).get_entries_p20ztl_k$ = function () {
  return EmptySet_getInstance();
};
var EmptyMap_instance;
function EmptyMap_getInstance() {
  if (EmptyMap_instance == null)
    new EmptyMap();
  return EmptyMap_instance;
}
function IntIterator() {
}
protoOf(IntIterator).next_20eer_k$ = function () {
  return this.nextInt_ujorgc_k$();
};
function EmptySet() {
  EmptySet_instance = this;
  this.serialVersionUID_1 = new Long(1993859828, 793161749);
}
protoOf(EmptySet).equals = function (other) {
  var tmp;
  if (!(other == null) ? isInterface(other, KtSet) : false) {
    tmp = other.isEmpty_y1axqb_k$();
  } else {
    tmp = false;
  }
  return tmp;
};
protoOf(EmptySet).hashCode = function () {
  return 0;
};
protoOf(EmptySet).toString = function () {
  return '[]';
};
protoOf(EmptySet).get_size_woubt6_k$ = function () {
  return 0;
};
protoOf(EmptySet).isEmpty_y1axqb_k$ = function () {
  return true;
};
protoOf(EmptySet).containsAll_4yme17_k$ = function (elements) {
  return elements.isEmpty_y1axqb_k$();
};
protoOf(EmptySet).containsAll_bwkf3g_k$ = function (elements) {
  return this.containsAll_4yme17_k$(elements);
};
protoOf(EmptySet).iterator_jk1svi_k$ = function () {
  return EmptyIterator_instance;
};
var EmptySet_instance;
function EmptySet_getInstance() {
  if (EmptySet_instance == null)
    new EmptySet();
  return EmptySet_instance;
}
function enumEntries(entries) {
  return new EnumEntriesList(entries);
}
function EnumEntriesList(entries) {
  AbstractList.call(this);
  this.entries_1 = entries;
}
protoOf(EnumEntriesList).get_size_woubt6_k$ = function () {
  return this.entries_1.length;
};
protoOf(EnumEntriesList).get_c1px32_k$ = function (index) {
  Companion_instance_3.checkElementIndex_s0yg86_k$(index, this.entries_1.length);
  return this.entries_1[index];
};
protoOf(EnumEntriesList).contains_qvgeh3_k$ = function (element) {
  if (element === null)
    return false;
  var target = getOrNull(this.entries_1, element.ordinal_1);
  return target === element;
};
protoOf(EnumEntriesList).contains_aljjnj_k$ = function (element) {
  if (!(element instanceof Enum))
    return false;
  return this.contains_qvgeh3_k$(element instanceof Enum ? element : THROW_CCE());
};
function getProgressionLastElement(start, end, step) {
  var tmp;
  if (step > 0) {
    tmp = start >= end ? end : end - differenceModulo(end, start, step) | 0;
  } else if (step < 0) {
    tmp = start <= end ? end : end + differenceModulo(start, end, -step | 0) | 0;
  } else {
    throw IllegalArgumentException_init_$Create$_0('Step is zero.');
  }
  return tmp;
}
function differenceModulo(a, b, c) {
  return mod(mod(a, c) - mod(b, c) | 0, c);
}
function mod(a, b) {
  var mod = a % b | 0;
  return mod >= 0 ? mod : mod + b | 0;
}
function Companion_6() {
  Companion_instance_6 = this;
  this.EMPTY_1 = new IntRange(1, 0);
}
var Companion_instance_6;
function Companion_getInstance_6() {
  if (Companion_instance_6 == null)
    new Companion_6();
  return Companion_instance_6;
}
function IntRange(start, endInclusive) {
  Companion_getInstance_6();
  IntProgression.call(this, start, endInclusive, 1);
}
protoOf(IntRange).get_start_iypx6h_k$ = function () {
  return this.first_1;
};
protoOf(IntRange).get_endInclusive_r07xpi_k$ = function () {
  return this.last_1;
};
protoOf(IntRange).contains_7q95ev_k$ = function (value) {
  return this.first_1 <= value && value <= this.last_1;
};
protoOf(IntRange).contains_3tkdvy_k$ = function (value) {
  return this.contains_7q95ev_k$(typeof value === 'number' ? value : THROW_CCE());
};
protoOf(IntRange).isEmpty_y1axqb_k$ = function () {
  return this.first_1 > this.last_1;
};
protoOf(IntRange).equals = function (other) {
  var tmp;
  if (other instanceof IntRange) {
    tmp = this.isEmpty_y1axqb_k$() && other.isEmpty_y1axqb_k$() || (this.first_1 === other.first_1 && this.last_1 === other.last_1);
  } else {
    tmp = false;
  }
  return tmp;
};
protoOf(IntRange).hashCode = function () {
  return this.isEmpty_y1axqb_k$() ? -1 : imul_0(31, this.first_1) + this.last_1 | 0;
};
protoOf(IntRange).toString = function () {
  return '' + this.first_1 + '..' + this.last_1;
};
function IntProgressionIterator(first, last, step) {
  IntIterator.call(this);
  this.step_1 = step;
  this.finalElement_1 = last;
  this.hasNext_1 = this.step_1 > 0 ? first <= last : first >= last;
  this.next_1 = this.hasNext_1 ? first : this.finalElement_1;
}
protoOf(IntProgressionIterator).hasNext_bitz1p_k$ = function () {
  return this.hasNext_1;
};
protoOf(IntProgressionIterator).nextInt_ujorgc_k$ = function () {
  var value = this.next_1;
  if (value === this.finalElement_1) {
    if (!this.hasNext_1)
      throw NoSuchElementException_init_$Create$();
    this.hasNext_1 = false;
  } else {
    this.next_1 = this.next_1 + this.step_1 | 0;
  }
  return value;
};
function Companion_7() {
}
var Companion_instance_7;
function Companion_getInstance_7() {
  return Companion_instance_7;
}
function IntProgression(start, endInclusive, step) {
  if (step === 0)
    throw IllegalArgumentException_init_$Create$_0('Step must be non-zero.');
  if (step === -2147483648)
    throw IllegalArgumentException_init_$Create$_0('Step must be greater than Int.MIN_VALUE to avoid overflow on negation.');
  this.first_1 = start;
  this.last_1 = getProgressionLastElement(start, endInclusive, step);
  this.step_1 = step;
}
protoOf(IntProgression).iterator_jk1svi_k$ = function () {
  return new IntProgressionIterator(this.first_1, this.last_1, this.step_1);
};
protoOf(IntProgression).isEmpty_y1axqb_k$ = function () {
  return this.step_1 > 0 ? this.first_1 > this.last_1 : this.first_1 < this.last_1;
};
protoOf(IntProgression).equals = function (other) {
  var tmp;
  if (other instanceof IntProgression) {
    tmp = this.isEmpty_y1axqb_k$() && other.isEmpty_y1axqb_k$() || (this.first_1 === other.first_1 && this.last_1 === other.last_1 && this.step_1 === other.step_1);
  } else {
    tmp = false;
  }
  return tmp;
};
protoOf(IntProgression).hashCode = function () {
  return this.isEmpty_y1axqb_k$() ? -1 : imul_0(31, imul_0(31, this.first_1) + this.last_1 | 0) + this.step_1 | 0;
};
protoOf(IntProgression).toString = function () {
  return this.step_1 > 0 ? '' + this.first_1 + '..' + this.last_1 + ' step ' + this.step_1 : '' + this.first_1 + ' downTo ' + this.last_1 + ' step ' + (-this.step_1 | 0);
};
function ClosedRange() {
}
function appendElement(_this__u8e3s4, element, transform) {
  if (!(transform == null)) {
    _this__u8e3s4.append_jgojdo_k$(transform(element));
  } else {
    if (element == null ? true : isCharSequence(element)) {
      _this__u8e3s4.append_jgojdo_k$(element);
    } else {
      if (element instanceof Char) {
        _this__u8e3s4.append_t84oo1_k$(element.value_1);
      } else {
        _this__u8e3s4.append_jgojdo_k$(toString_0(element));
      }
    }
  }
}
function Point(x, y) {
  this.x_1 = x;
  this.y_1 = y;
}
protoOf(Point).distance_o23qk8_k$ = function (q) {
  var dx = this.x_1 - q.x_1;
  var dy = this.y_1 - q.y_1;
  // Inline function 'kotlin.math.sqrt' call
  var x = dx * dx + dy * dy;
  return Math.sqrt(x);
};
protoOf(Point).toString = function () {
  return 'Point(x=' + this.x_1 + ', y=' + this.y_1 + ')';
};
protoOf(Point).hashCode = function () {
  var result = getNumberHashCode(this.x_1);
  result = imul_0(result, 31) + getNumberHashCode(this.y_1) | 0;
  return result;
};
protoOf(Point).equals = function (other) {
  if (this === other)
    return true;
  if (!(other instanceof Point))
    return false;
  var tmp0_other_with_cast = other instanceof Point ? other : THROW_CCE();
  if (!equals(this.x_1, tmp0_other_with_cast.x_1))
    return false;
  if (!equals(this.y_1, tmp0_other_with_cast.y_1))
    return false;
  return true;
};
var Action_LOUDER_instance;
var Action_QUIETER_instance;
var Action_APP_instance;
var Action_HOME_instance;
var Action_LOCK_instance;
var Action_BACK_instance;
var Action_RECENTS_instance;
var Action_OFF_instance;
var Action_TAP_instance;
var Action_SCROLL_UP_instance;
var Action_SCROLL_DOWN_instance;
var Action_STOP_instance;
function valueOf(value) {
  switch (value) {
    case 'LOUDER':
      return Action_LOUDER_getInstance();
    case 'QUIETER':
      return Action_QUIETER_getInstance();
    case 'APP':
      return Action_APP_getInstance();
    case 'HOME':
      return Action_HOME_getInstance();
    case 'LOCK':
      return Action_LOCK_getInstance();
    case 'BACK':
      return Action_BACK_getInstance();
    case 'RECENTS':
      return Action_RECENTS_getInstance();
    case 'OFF':
      return Action_OFF_getInstance();
    case 'TAP':
      return Action_TAP_getInstance();
    case 'SCROLL_UP':
      return Action_SCROLL_UP_getInstance();
    case 'SCROLL_DOWN':
      return Action_SCROLL_DOWN_getInstance();
    case 'STOP':
      return Action_STOP_getInstance();
    default:
      Action_initEntries();
      THROW_IAE('No enum constant value.');
      break;
  }
}
var Action_entriesInitialized;
function Action_initEntries() {
  if (Action_entriesInitialized)
    return Unit_instance;
  Action_entriesInitialized = true;
  Action_LOUDER_instance = new Action('LOUDER', 0);
  Action_QUIETER_instance = new Action('QUIETER', 1);
  Action_APP_instance = new Action('APP', 2);
  Action_HOME_instance = new Action('HOME', 3);
  Action_LOCK_instance = new Action('LOCK', 4);
  Action_BACK_instance = new Action('BACK', 5);
  Action_RECENTS_instance = new Action('RECENTS', 6);
  Action_OFF_instance = new Action('OFF', 7);
  Action_TAP_instance = new Action('TAP', 8);
  Action_SCROLL_UP_instance = new Action('SCROLL_UP', 9);
  Action_SCROLL_DOWN_instance = new Action('SCROLL_DOWN', 10);
  Action_STOP_instance = new Action('STOP', 11);
}
function Action(name, ordinal) {
  Enum.call(this, name, ordinal);
}
protoOf(Action).get_adjustable_cin01e_k$ = function () {
  switch (this.ordinal_1) {
    case 8:
    case 9:
    case 10:
    case 11:
      return false;
    default:
      return true;
  }
};
var Pose_UP_instance;
var Pose_DOWN_instance;
var Pose_V_instance;
var Pose_FIST_instance;
var Pose_PALM_instance;
var Pose_CALL_instance;
var Pose_POINT_instance;
var Pose_PINCH_instance;
var Pose_SWIPE_UP_instance;
var Pose_SWIPE_DOWN_instance;
var Pose_BOTH_instance;
var Pose_NONE_instance;
function values() {
  return [Pose_UP_getInstance(), Pose_DOWN_getInstance(), Pose_V_getInstance(), Pose_FIST_getInstance(), Pose_PALM_getInstance(), Pose_CALL_getInstance(), Pose_POINT_getInstance(), Pose_PINCH_getInstance(), Pose_SWIPE_UP_getInstance(), Pose_SWIPE_DOWN_getInstance(), Pose_BOTH_getInstance(), Pose_NONE_getInstance()];
}
function get_entries() {
  if ($ENTRIES == null)
    $ENTRIES = enumEntries(values());
  return $ENTRIES;
}
var Pose_entriesInitialized;
function Pose_initEntries() {
  if (Pose_entriesInitialized)
    return Unit_instance;
  Pose_entriesInitialized = true;
  Pose_UP_instance = new Pose('UP', 0, Action_LOUDER_getInstance());
  Pose_DOWN_instance = new Pose('DOWN', 1, Action_QUIETER_getInstance());
  Pose_V_instance = new Pose('V', 2, Action_APP_getInstance());
  Pose_FIST_instance = new Pose('FIST', 3, Action_LOCK_getInstance());
  Pose_PALM_instance = new Pose('PALM', 4, Action_HOME_getInstance());
  Pose_CALL_instance = new Pose('CALL', 5, Action_BACK_getInstance());
  Pose_POINT_instance = new Pose('POINT', 6);
  Pose_PINCH_instance = new Pose('PINCH', 7, Action_TAP_getInstance());
  Pose_SWIPE_UP_instance = new Pose('SWIPE_UP', 8, Action_SCROLL_UP_getInstance());
  Pose_SWIPE_DOWN_instance = new Pose('SWIPE_DOWN', 9, Action_SCROLL_DOWN_getInstance());
  Pose_BOTH_instance = new Pose('BOTH', 10, Action_STOP_getInstance());
  Pose_NONE_instance = new Pose('NONE', 11);
}
var $ENTRIES;
function Pose(name, ordinal, default_0) {
  default_0 = default_0 === VOID ? Action_OFF_getInstance() : default_0;
  Enum.call(this, name, ordinal);
  this.default_1 = default_0;
}
protoOf(Pose).get_adjustable_cin01e_k$ = function () {
  return !this.default_1.equals(Action_OFF_getInstance()) && this.default_1.get_adjustable_cin01e_k$();
};
function d($this, i, j) {
  return $this.points_1.get_c1px32_k$(i).distance_o23qk8_k$($this.points_1.get_c1px32_k$(j));
}
function straight($this, a, b, c) {
  var u = $this.points_1.get_c1px32_k$(a);
  var v = $this.points_1.get_c1px32_k$(b);
  var w = $this.points_1.get_c1px32_k$(c);
  var dot = (v.x_1 - u.x_1) * (w.x_1 - v.x_1) + (v.y_1 - u.y_1) * (w.y_1 - v.y_1);
  return dot > 0.55 * d($this, a, b) * d($this, b, c);
}
function Hand(points, right) {
  this.points_1 = points;
  this.right_1 = right;
  // Inline function 'kotlin.require' call
  // Inline function 'kotlin.contracts.contract' call
  // Inline function 'kotlin.require' call
  // Inline function 'kotlin.contracts.contract' call
  if (!(this.points_1.get_size_woubt6_k$() === 21)) {
    // Inline function 'kotlin.require.<anonymous>' call
    var message = 'Failed requirement.';
    throw IllegalArgumentException_init_$Create$_0(toString_1(message));
  }
  var tmp = this;
  // Inline function 'kotlin.math.max' call
  var a = d(this, 0, 9);
  var b = d(this, 5, 17);
  tmp.size_1 = Math.max(a, b);
  this.gap_1 = d(this, 4, 8) / this.size_1;
  var mask = 0;
  var inductionVariable = 1;
  if (inductionVariable <= 4)
    do {
      var i = inductionVariable;
      inductionVariable = inductionVariable + 1 | 0;
      var knuckle = 1 + imul_0(i, 4) | 0;
      var tip = knuckle + 3 | 0;
      if (straight(this, knuckle, knuckle + 1 | 0, tip) && d(this, 0, tip) > d(this, 0, knuckle + 1 | 0) * 1.1 && d(this, knuckle, tip) > this.size_1 * 0.43)
        mask = mask | 1 << i;
    }
     while (inductionVariable <= 4);
  var thumb = straight(this, 2, 3, 4) && d(this, 4, 17) > this.size_1 * 1.1 && d(this, 4, 9) > this.size_1 * 0.62 && d(this, 2, 4) > this.size_1 * 0.35;
  this.fingers_1 = thumb ? mask | 1 : mask;
  var dy = this.points_1.get_c1px32_k$(4).y_1 - this.points_1.get_c1px32_k$(2).y_1;
  var dx = this.points_1.get_c1px32_k$(4).x_1 - this.points_1.get_c1px32_k$(2).x_1;
  // Inline function 'kotlin.math.abs' call
  var tmp_0 = Math.abs(dy);
  // Inline function 'kotlin.math.max' call
  // Inline function 'kotlin.math.abs' call
  var a_0 = Math.abs(dx);
  var b_0 = this.size_1 * 0.34;
  var vertical = tmp_0 > Math.max(a_0, b_0);
  var tmp_1 = this;
  var tmp_2;
  if (this.size_1 < 1.0 || !isFinite(this.size_1)) {
    tmp_2 = Pose_NONE_getInstance();
  } else {
    if (mask === 30) {
      tmp_2 = Pose_PALM_getInstance();
    } else {
      if (mask === 6) {
        tmp_2 = Pose_V_getInstance();
      } else {
        if (mask === 2 && this.gap_1 > 0.36) {
          tmp_2 = Pose_POINT_getInstance();
        } else {
          if (mask === 16 && thumb) {
            tmp_2 = Pose_CALL_getInstance();
          } else {
            if (!(mask === 0)) {
              tmp_2 = Pose_NONE_getInstance();
            } else {
              if (thumb && vertical && this.gap_1 > 0.5 && d(this, 0, 8) < this.size_1 * 1.2) {
                tmp_2 = dy < 0 ? Pose_UP_getInstance() : Pose_DOWN_getInstance();
              } else {
                var tmp_3;
                if (!thumb && d(this, 4, 9) < this.size_1 * 0.65 && d(this, 4, 17) < this.size_1 * 1.06) {
                  var tmp$ret$5;
                  $l$block_0: {
                    // Inline function 'kotlin.collections.all' call
                    var this_0 = numberRangeToNumber(1, 4);
                    var tmp_4;
                    if (isInterface(this_0, Collection)) {
                      tmp_4 = this_0.isEmpty_y1axqb_k$();
                    } else {
                      tmp_4 = false;
                    }
                    if (tmp_4) {
                      tmp$ret$5 = true;
                      break $l$block_0;
                    }
                    var inductionVariable_0 = this_0.first_1;
                    var last = this_0.last_1;
                    if (inductionVariable_0 <= last)
                      do {
                        var element = inductionVariable_0;
                        inductionVariable_0 = inductionVariable_0 + 1 | 0;
                        // Inline function 'app.ishara.Hand.<anonymous>' call
                        var it = element;
                        if (!(d(this, 0, imul_0(it, 4) + 4 | 0) < this.size_1 * 1.18)) {
                          tmp$ret$5 = false;
                          break $l$block_0;
                        }
                      }
                       while (!(element === last));
                    tmp$ret$5 = true;
                  }
                  tmp_3 = tmp$ret$5;
                } else {
                  tmp_3 = false;
                }
                if (tmp_3) {
                  tmp_2 = Pose_FIST_getInstance();
                } else {
                  tmp_2 = Pose_NONE_getInstance();
                }
              }
            }
          }
        }
      }
    }
  }
  tmp_1.pose_1 = tmp_2;
}
function Options(bindings, dwell, pointer, scroll) {
  bindings = bindings === VOID ? emptyMap() : bindings;
  dwell = dwell === VOID ? 750 : dwell;
  pointer = pointer === VOID ? true : pointer;
  scroll = scroll === VOID ? true : scroll;
  this.bindings_1 = bindings;
  this.dwell_1 = dwell;
  this.pointer_1 = pointer;
  this.scroll_1 = scroll;
}
protoOf(Options).action_vnq5kj_k$ = function (pose) {
  var tmp0_elvis_lhs = this.bindings_1.get_wei43m_k$(pose);
  return tmp0_elvis_lhs == null ? pose.default_1 : tmp0_elvis_lhs;
};
protoOf(Options).toString = function () {
  return 'Options(bindings=' + toString_1(this.bindings_1) + ', dwell=' + this.dwell_1 + ', pointer=' + this.pointer_1 + ', scroll=' + this.scroll_1 + ')';
};
protoOf(Options).hashCode = function () {
  var result = hashCode(this.bindings_1);
  result = imul_0(result, 31) + this.dwell_1 | 0;
  result = imul_0(result, 31) + getBooleanHashCode(this.pointer_1) | 0;
  result = imul_0(result, 31) + getBooleanHashCode(this.scroll_1) | 0;
  return result;
};
protoOf(Options).equals = function (other) {
  if (this === other)
    return true;
  if (!(other instanceof Options))
    return false;
  var tmp0_other_with_cast = other instanceof Options ? other : THROW_CCE();
  if (!equals(this.bindings_1, tmp0_other_with_cast.bindings_1))
    return false;
  if (!(this.dwell_1 === tmp0_other_with_cast.dwell_1))
    return false;
  if (!(this.pointer_1 === tmp0_other_with_cast.pointer_1))
    return false;
  if (!(this.scroll_1 === tmp0_other_with_cast.scroll_1))
    return false;
  return true;
};
function Signal(pose, action, progress, cursor) {
  pose = pose === VOID ? Pose_NONE_getInstance() : pose;
  action = action === VOID ? null : action;
  progress = progress === VOID ? 0.0 : progress;
  cursor = cursor === VOID ? null : cursor;
  this.pose_1 = pose;
  this.action_1 = action;
  this.progress_1 = progress;
  this.cursor_1 = cursor;
}
protoOf(Signal).toString = function () {
  return 'Signal(pose=' + this.pose_1.toString() + ', action=' + toString_0(this.action_1) + ', progress=' + this.progress_1 + ', cursor=' + toString_0(this.cursor_1) + ')';
};
protoOf(Signal).hashCode = function () {
  var result = this.pose_1.hashCode();
  result = imul_0(result, 31) + (this.action_1 == null ? 0 : this.action_1.hashCode()) | 0;
  result = imul_0(result, 31) + getNumberHashCode(this.progress_1) | 0;
  result = imul_0(result, 31) + (this.cursor_1 == null ? 0 : this.cursor_1.hashCode()) | 0;
  return result;
};
protoOf(Signal).equals = function (other) {
  if (this === other)
    return true;
  if (!(other instanceof Signal))
    return false;
  var tmp0_other_with_cast = other instanceof Signal ? other : THROW_CCE();
  if (!this.pose_1.equals(tmp0_other_with_cast.pose_1))
    return false;
  if (!equals(this.action_1, tmp0_other_with_cast.action_1))
    return false;
  if (!equals(this.progress_1, tmp0_other_with_cast.progress_1))
    return false;
  if (!equals(this.cursor_1, tmp0_other_with_cast.cursor_1))
    return false;
  return true;
};
function dropPointer($this) {
  $this.pointer_1 = null;
  $this.lastPoint_1 = new Long(-1, -1);
  $this.pinchStart_1 = new Long(-1, -1);
  $this.tapped_1 = false;
}
function reset($this) {
  $this.candidate_1 = Pose_NONE_getInstance();
  $this.previousPalm_1 = null;
  $this.fired_1 = null;
  dropPointer($this);
}
function pointOrPinch($this, hand, w, h, now) {
  var armed = !($this.pointer_1 == null) && $this.lastPoint_1.compareTo_kvbqny_k$(new Long(0, 0)) >= 0 && now.minus_eam86m_k$($this.lastPoint_1).compareTo_kvbqny_k$(new Long(420, 0)) <= 0;
  if (armed && hand.gap_1 < ($this.pinchStart_1.compareTo_kvbqny_k$(new Long(0, 0)) >= 0 ? 0.43 : 0.26) && hand.points_1.get_c1px32_k$(4).distance_o23qk8_k$(hand.points_1.get_c1px32_k$(0)) > hand.size_1 * 0.94) {
    if ($this.pinchStart_1.compareTo_kvbqny_k$(new Long(0, 0)) < 0)
      $this.pinchStart_1 = now;
    $this.lastPoint_1 = now;
    // Inline function 'kotlin.Long.div' call
    var tmp$ret$0 = now.minus_eam86m_k$($this.pinchStart_1).toDouble_ygsx0s_k$() / 100.0;
    var progress = coerceAtMost(tmp$ret$0, 1.0);
    var click = !$this.tapped_1 && progress >= 1 && now.compareTo_kvbqny_k$($this.nextAllowed_1) >= 0;
    if (click) {
      $this.tapped_1 = true;
      var tmp = $this;
      // Inline function 'kotlin.Long.plus' call
      tmp.nextAllowed_1 = now.plus_eydew_k$(toLong(550));
    }
    return new Signal(Pose_PINCH_getInstance(), click ? Action_TAP_getInstance() : null, progress, $this.pointer_1);
  }
  if (!hand.pose_1.equals(Pose_POINT_getInstance())) {
    if (armed && (hand.pose_1.equals(Pose_FIST_getInstance()) || hand.pose_1.equals(Pose_NONE_getInstance()))) {
      return new Signal(Pose_POINT_getInstance(), VOID, VOID, $this.pointer_1);
    }
    dropPointer($this);
    return null;
  }
  if (!$this.candidate_1.equals(Pose_POINT_getInstance())) {
    $this.candidate_1 = Pose_POINT_getInstance();
    $this.since_1 = now;
  }
  if (hand.gap_1 >= 0.46) {
    $this.tapped_1 = false;
    $this.pinchStart_1 = new Long(-1, -1);
  }
  // Inline function 'kotlin.Long.div' call
  var tmp$ret$2 = now.minus_eam86m_k$($this.since_1).toDouble_ygsx0s_k$() / 220.0;
  var ready = coerceAtMost(tmp$ret$2, 1.0);
  if (ready >= 1) {
    var tip = hand.points_1.get_c1px32_k$(8);
    var x = coerceIn(0.5 + (tip.x_1 / w - 0.5) * 1.52, 0.0, 1.0);
    var y = coerceIn(0.5 + (tip.y_1 / h - 0.38) * 1.76, 0.0, 1.0);
    var old = $this.pointer_1;
    $this.pointer_1 = old == null ? new Point(x, y) : new Point(old.x_1 * 0.48 + x * 0.52, old.y_1 * 0.48 + y * 0.52);
    $this.lastPoint_1 = now;
  }
  return new Signal(Pose_POINT_getInstance(), VOID, ready, $this.pointer_1);
}
function hold($this, pose, palm, now) {
  if (pose.equals(Pose_NONE_getInstance()) || pose.equals(Pose_POINT_getInstance())) {
    $this.candidate_1 = Pose_NONE_getInstance();
    return new Signal(pose);
  }
  if (!$this.candidate_1.equals(pose)) {
    $this.candidate_1 = pose;
    $this.origin_1 = palm;
    $this.since_1 = now;
    $this.fired_1 = null;
  }
  var elapsed = now.minus_eam86m_k$($this.since_1);
  var latched = $this.fired_1;
  if (!(latched == null) && !equals(latched, pose))
    return new Signal(latched, VOID, 1.0);
  var tmp;
  if (pose.equals(Pose_PALM_getInstance()) && $this.options_1.scroll_1 && latched == null) {
    // Inline function 'kotlin.ranges.contains' call
    var this_0 = numberRangeToNumber(100, 700);
    tmp = contains_0(isInterface(this_0, ClosedRange) ? this_0 : THROW_CCE(), elapsed);
  } else {
    tmp = false;
  }
  if (tmp) {
    var dy = palm.y_1 - $this.origin_1.y_1;
    var tmp_0;
    // Inline function 'kotlin.math.abs' call
    if (Math.abs(dy) >= 0.135) {
      // Inline function 'kotlin.math.abs' call
      var tmp_1 = Math.abs(dy);
      // Inline function 'kotlin.math.abs' call
      var x = palm.x_1 - $this.origin_1.x_1;
      tmp_0 = tmp_1 > Math.abs(x) * 1.35;
    } else {
      tmp_0 = false;
    }
    if (tmp_0) {
      var swipe = dy < 0 ? Pose_SWIPE_UP_getInstance() : Pose_SWIPE_DOWN_getInstance();
      $this.fired_1 = swipe;
      if (now.compareTo_kvbqny_k$($this.nextAllowed_1) < 0)
        return new Signal(swipe);
      var tmp_2 = $this;
      // Inline function 'kotlin.Long.plus' call
      tmp_2.nextAllowed_1 = now.plus_eydew_k$(toLong(600));
      return new Signal(swipe, swipe.default_1, 1.0);
    }
  }
  var action = $this.options_1.action_vnq5kj_k$(pose);
  var volume = action.equals(Action_LOUDER_getInstance()) || action.equals(Action_QUIETER_getInstance());
  var tmp_3;
  if (action.equals(Action_LOCK_getInstance())) {
    tmp_3 = 2000;
  } else if (action.equals(Action_STOP_getInstance())) {
    tmp_3 = 1600;
  } else if (pose.equals(Pose_PALM_getInstance()) && $this.options_1.scroll_1) {
    // Inline function 'kotlin.math.max' call
    var b = $this.options_1.dwell_1;
    tmp_3 = Math.max(850, b);
  } else if (volume) {
    tmp_3 = imul_0($this.options_1.dwell_1, 2) / 3 | 0;
  } else {
    tmp_3 = $this.options_1.dwell_1;
  }
  var duration = tmp_3;
  var progress = coerceIn(elapsed.toDouble_ygsx0s_k$() / duration, 0.0, 1.0);
  if (progress >= 1 && now.compareTo_kvbqny_k$($this.nextAllowed_1) >= 0 && ($this.fired_1 == null || volume) && !action.equals(Action_OFF_getInstance())) {
    $this.fired_1 = pose;
    var tmp_4 = $this;
    // Inline function 'kotlin.Long.plus' call
    var other = volume ? 450 : 650;
    tmp_4.nextAllowed_1 = now.plus_eydew_k$(toLong(other));
    return new Signal(pose, action, progress);
  }
  return new Signal(pose, VOID, progress);
}
function GestureEngine(options) {
  options = options === VOID ? new Options() : options;
  this.options_1 = options;
  this.previousFrame_1 = new Long(-1, -1);
  this.previousPalm_1 = null;
  this.candidate_1 = Pose_NONE_getInstance();
  this.since_1 = new Long(0, 0);
  this.origin_1 = new Point(0.0, 0.0);
  this.fired_1 = null;
  this.nextAllowed_1 = new Long(0, 0);
  this.lastPoint_1 = new Long(-1, -1);
  this.pointer_1 = null;
  this.pinchStart_1 = new Long(-1, -1);
  this.tapped_1 = false;
}
protoOf(GestureEngine).step_nd0ymg_k$ = function (hands, width, height, now) {
  // Inline function 'kotlin.ranges.contains' call
  var this_0 = numberRangeToNumber(0, 350);
  var value = now.minus_eam86m_k$(this.previousFrame_1);
  if (!contains_0(isInterface(this_0, ClosedRange) ? this_0 : THROW_CCE(), value)) {
    reset(this);
  }
  this.previousFrame_1 = now;
  var tmp;
  if (width <= 0 || height <= 0 || hands.isEmpty_y1axqb_k$()) {
    tmp = true;
  } else {
    var tmp$ret$1;
    $l$block_0: {
      // Inline function 'kotlin.collections.any' call
      var tmp_0;
      if (isInterface(hands, Collection)) {
        tmp_0 = hands.isEmpty_y1axqb_k$();
      } else {
        tmp_0 = false;
      }
      if (tmp_0) {
        tmp$ret$1 = false;
        break $l$block_0;
      }
      var tmp0_iterator = hands.iterator_jk1svi_k$();
      while (tmp0_iterator.hasNext_bitz1p_k$()) {
        var element = tmp0_iterator.next_20eer_k$();
        // Inline function 'app.ishara.GestureEngine.step.<anonymous>' call
        // Inline function 'kotlin.comparisons.minOf' call
        var tmp$ret$2 = Math.min(width, height);
        if (element.size_1 < tmp$ret$2 * 0.045) {
          tmp$ret$1 = true;
          break $l$block_0;
        }
      }
      tmp$ret$1 = false;
    }
    tmp = tmp$ret$1;
  }
  if (tmp) {
    reset(this);
    return new Signal();
  }
  var single = singleOrNull(hands);
  if (single == null) {
    dropPointer(this);
    this.previousPalm_1 = null;
    var tmp_1;
    if (!(hands.get_size_woubt6_k$() === 2)) {
      tmp_1 = true;
    } else {
      var tmp$ret$4;
      $l$block_2: {
        // Inline function 'kotlin.collections.any' call
        var tmp_2;
        if (isInterface(hands, Collection)) {
          tmp_2 = hands.isEmpty_y1axqb_k$();
        } else {
          tmp_2 = false;
        }
        if (tmp_2) {
          tmp$ret$4 = false;
          break $l$block_2;
        }
        var tmp0_iterator_0 = hands.iterator_jk1svi_k$();
        while (tmp0_iterator_0.hasNext_bitz1p_k$()) {
          var element_0 = tmp0_iterator_0.next_20eer_k$();
          // Inline function 'app.ishara.GestureEngine.step.<anonymous>' call
          if (!element_0.pose_1.equals(Pose_PALM_getInstance())) {
            tmp$ret$4 = true;
            break $l$block_2;
          }
        }
        tmp$ret$4 = false;
      }
      tmp_1 = tmp$ret$4;
    }
    if (tmp_1) {
      reset(this);
      return new Signal();
    }
    return hold(this, Pose_BOTH_getInstance(), this.origin_1, now);
  }
  // Inline function 'kotlin.let' call
  // Inline function 'kotlin.contracts.contract' call
  // Inline function 'app.ishara.GestureEngine.step.<anonymous>' call
  var it = single.points_1.get_c1px32_k$(9);
  var palm = new Point(it.x_1 / width, it.y_1 / height);
  var tmp0_safe_receiver = this.previousPalm_1;
  var tmp_3;
  if (tmp0_safe_receiver == null) {
    tmp_3 = null;
  } else {
    // Inline function 'kotlin.let' call
    // Inline function 'kotlin.contracts.contract' call
    // Inline function 'app.ishara.GestureEngine.step.<anonymous>' call
    tmp_3 = palm.distance_o23qk8_k$(tmp0_safe_receiver) > 0.32;
  }
  if (tmp_3 === true) {
    reset(this);
  }
  this.previousPalm_1 = palm;
  if (this.options_1.pointer_1) {
    var motion = pointOrPinch(this, single, width, height, now);
    if (!(motion == null))
      return motion;
  }
  return hold(this, single.pose_1, palm, now);
};
function Action_LOUDER_getInstance() {
  Action_initEntries();
  return Action_LOUDER_instance;
}
function Action_QUIETER_getInstance() {
  Action_initEntries();
  return Action_QUIETER_instance;
}
function Action_APP_getInstance() {
  Action_initEntries();
  return Action_APP_instance;
}
function Action_HOME_getInstance() {
  Action_initEntries();
  return Action_HOME_instance;
}
function Action_LOCK_getInstance() {
  Action_initEntries();
  return Action_LOCK_instance;
}
function Action_BACK_getInstance() {
  Action_initEntries();
  return Action_BACK_instance;
}
function Action_RECENTS_getInstance() {
  Action_initEntries();
  return Action_RECENTS_instance;
}
function Action_OFF_getInstance() {
  Action_initEntries();
  return Action_OFF_instance;
}
function Action_TAP_getInstance() {
  Action_initEntries();
  return Action_TAP_instance;
}
function Action_SCROLL_UP_getInstance() {
  Action_initEntries();
  return Action_SCROLL_UP_instance;
}
function Action_SCROLL_DOWN_getInstance() {
  Action_initEntries();
  return Action_SCROLL_DOWN_instance;
}
function Action_STOP_getInstance() {
  Action_initEntries();
  return Action_STOP_instance;
}
function Pose_UP_getInstance() {
  Pose_initEntries();
  return Pose_UP_instance;
}
function Pose_DOWN_getInstance() {
  Pose_initEntries();
  return Pose_DOWN_instance;
}
function Pose_V_getInstance() {
  Pose_initEntries();
  return Pose_V_instance;
}
function Pose_FIST_getInstance() {
  Pose_initEntries();
  return Pose_FIST_instance;
}
function Pose_PALM_getInstance() {
  Pose_initEntries();
  return Pose_PALM_instance;
}
function Pose_CALL_getInstance() {
  Pose_initEntries();
  return Pose_CALL_instance;
}
function Pose_POINT_getInstance() {
  Pose_initEntries();
  return Pose_POINT_instance;
}
function Pose_PINCH_getInstance() {
  Pose_initEntries();
  return Pose_PINCH_instance;
}
function Pose_SWIPE_UP_getInstance() {
  Pose_initEntries();
  return Pose_SWIPE_UP_instance;
}
function Pose_SWIPE_DOWN_getInstance() {
  Pose_initEntries();
  return Pose_SWIPE_DOWN_instance;
}
function Pose_BOTH_getInstance() {
  Pose_initEntries();
  return Pose_BOTH_instance;
}
function Pose_NONE_getInstance() {
  Pose_initEntries();
  return Pose_NONE_instance;
}
function Trainer(options) {
  var tmp = this;
  // Inline function 'kotlin.collections.associateWith' call
  // Inline function 'kotlin.collections.filter' call
  // Inline function 'kotlin.collections.filterTo' call
  var this_0 = get_entries();
  var destination = ArrayList_init_$Create$();
  var tmp0_iterator = this_0.iterator_jk1svi_k$();
  while (tmp0_iterator.hasNext_bitz1p_k$()) {
    var element = tmp0_iterator.next_20eer_k$();
    // Inline function 'Trainer.machine.<anonymous>' call
    if (element.get_adjustable_cin01e_k$()) {
      destination.add_utx5q5_k$(element);
    }
  }
  var result = LinkedHashMap_init_$Create$_0(coerceAtLeast(mapCapacity(collectionSizeOrDefault(destination, 10)), 16));
  // Inline function 'kotlin.collections.associateWithTo' call
  var tmp0_iterator_0 = destination.iterator_jk1svi_k$();
  while (tmp0_iterator_0.hasNext_bitz1p_k$()) {
    var element_0 = tmp0_iterator_0.next_20eer_k$();
    // Inline function 'Trainer.machine.<anonymous>' call
    var tmp_0 = options.bindings[element_0.name_1];
    var tmp$ret$3 = valueOf((!(tmp_0 == null) ? typeof tmp_0 === 'string' : false) ? tmp_0 : THROW_CCE());
    result.put_4fpzoq_k$(element_0, tmp$ret$3);
  }
  var tmp_1 = result;
  var tmp_2 = options.dwell;
  var tmp_3 = (!(tmp_2 == null) ? typeof tmp_2 === 'number' : false) ? tmp_2 : THROW_CCE();
  var tmp_4 = options.pointer;
  var tmp_5 = (!(tmp_4 == null) ? typeof tmp_4 === 'boolean' : false) ? tmp_4 : THROW_CCE();
  var tmp_6 = options.scroll;
  tmp.machine_1 = new GestureEngine(new Options(tmp_1, tmp_3, tmp_5, (!(tmp_6 == null) ? typeof tmp_6 === 'boolean' : false) ? tmp_6 : THROW_CCE()));
}
protoOf(Trainer).read = function (input, width, height, time) {
  // Inline function 'kotlin.collections.List' call
  var tmp = input.length;
  // Inline function 'kotlin.collections.MutableList' call
  var size = (!(tmp == null) ? typeof tmp === 'number' : false) ? tmp : THROW_CCE();
  var list = ArrayList_init_$Create$_0(size);
  // Inline function 'kotlin.repeat' call
  // Inline function 'kotlin.contracts.contract' call
  var inductionVariable = 0;
  if (inductionVariable < size)
    do {
      var index = inductionVariable;
      inductionVariable = inductionVariable + 1 | 0;
      // Inline function 'kotlin.collections.MutableList.<anonymous>' call
      // Inline function 'Trainer.read.<anonymous>' call
      var item = input[index];
      // Inline function 'kotlin.collections.List' call
      // Inline function 'kotlin.collections.MutableList' call
      var list_0 = ArrayList_init_$Create$_0(21);
      // Inline function 'kotlin.repeat' call
      // Inline function 'kotlin.contracts.contract' call
      var inductionVariable_0 = 0;
      if (inductionVariable_0 < 21)
        do {
          var index_0 = inductionVariable_0;
          inductionVariable_0 = inductionVariable_0 + 1 | 0;
          // Inline function 'kotlin.collections.MutableList.<anonymous>' call
          // Inline function 'Trainer.read.<anonymous>.<anonymous>' call
          var point = item.points[index_0];
          var tmp_0 = point[0];
          var tmp_1 = ((!(tmp_0 == null) ? typeof tmp_0 === 'number' : false) ? tmp_0 : THROW_CCE()) * width;
          var tmp_2 = point[1];
          var tmp$ret$0 = new Point(tmp_1, ((!(tmp_2 == null) ? typeof tmp_2 === 'number' : false) ? tmp_2 : THROW_CCE()) * height);
          list_0.add_utx5q5_k$(tmp$ret$0);
        }
         while (inductionVariable_0 < 21);
      var tmp_3 = list_0;
      var tmp_4 = item.right;
      var hand = new Hand(tmp_3, (!(tmp_4 == null) ? typeof tmp_4 === 'boolean' : false) ? tmp_4 : THROW_CCE());
      item.fingers = hand.fingers_1;
      list.add_utx5q5_k$(hand);
    }
     while (inductionVariable < size);
  var hands = list;
  var signal = this.machine_1.step_nd0ymg_k$(hands, width, height, numberToLong(time));
  var frame = {};
  frame.width = width;
  frame.height = height;
  frame.hands = input;
  var tmp0_safe_receiver = signal.action_1;
  frame.action = tmp0_safe_receiver == null ? null : tmp0_safe_receiver.name_1;
  frame.pose = signal.pose_1.name_1;
  frame.progress = signal.progress_1;
  var tmp1_safe_receiver = signal.cursor_1;
  var tmp_5;
  if (tmp1_safe_receiver == null) {
    tmp_5 = null;
  } else {
    // Inline function 'kotlin.let' call
    // Inline function 'kotlin.contracts.contract' call
    // Inline function 'Trainer.read.<anonymous>' call
    // Inline function 'kotlin.arrayOf' call
    // Inline function 'kotlin.js.unsafeCast' call
    // Inline function 'kotlin.js.asDynamic' call
    tmp_5 = [tmp1_safe_receiver.x_1, tmp1_safe_receiver.y_1];
  }
  frame.cursor = tmp_5;
  return frame;
};
//region block: post-declaration
protoOf(InternalHashMap).containsAllEntries_m9iqdx_k$ = containsAllEntries;
//endregion
//region block: init
Unit_instance = new Unit();
Companion_instance = new Companion();
DoubleCompanionObject_instance = new DoubleCompanionObject();
Companion_instance_2 = new Companion_2();
Companion_instance_3 = new Companion_3();
Companion_instance_4 = new Companion_4();
Companion_instance_5 = new Companion_5();
EmptyIterator_instance = new EmptyIterator();
Companion_instance_7 = new Companion_7();
//endregion
//region block: exports
export {
  Trainer as Trainer,
};
//endregion
