class ToyotaEnhancedObdConfig {
  const ToyotaEnhancedObdConfig({this.enabled = false});

  final bool enabled;
}

class ToyotaEcuTarget {
  const ToyotaEcuTarget({
    required this.id,
    required this.nameAr,
    required this.txHeader,
    required this.rxFilter,
  });

  final String id;
  final String nameAr;
  final String txHeader;
  final String rxFilter;
}

class ToyotaElmTargets {
  static const _targets = <ToyotaEcuTarget>[
    ToyotaEcuTarget(
      id: 'ecm',
      nameAr: 'وحدة التحكم بالمحرك',
      txHeader: '7E0',
      rxFilter: '7E8',
    ),
    ToyotaEcuTarget(
      id: 'abs_vsc',
      nameAr: 'الفرامل والثبات ABS/VSC',
      txHeader: '7B0',
      rxFilter: '7B8',
    ),
    ToyotaEcuTarget(
      id: 'srs',
      nameAr: 'الوسائد الهوائية SRS',
      txHeader: '780',
      rxFilter: '788',
    ),
  ];

  static List<ToyotaEcuTarget> available({
    ToyotaEnhancedObdConfig config = const ToyotaEnhancedObdConfig(),
  }) =>
      config.enabled ? _targets : const <ToyotaEcuTarget>[];
}

class IsoTpReassembler {
  IsoTpReassembler({
    ToyotaEnhancedObdConfig config = const ToyotaEnhancedObdConfig(),
  }) : _enabled = config.enabled;

  static const _maxPayloadLength = 0xFFF;

  final bool _enabled;
  int? _expectedLength;
  int _nextSequence = 1;
  final List<int> _buffer = [];

  bool get needsFlowControl => _expectedLength != null;

  void reset() {
    _expectedLength = null;
    _nextSequence = 1;
    _buffer.clear();
  }

  List<int>? feedFrame(String rawLine) {
    if (!_enabled) return null;

    final tokens = rawLine
        .trim()
        .toUpperCase()
        .split(RegExp(r'\s+'))
        .where((token) => RegExp(r'^[0-9A-F]{1,3}$').hasMatch(token))
        .toList();
    if (tokens.isEmpty) return null;

    var bytes = tokens.map((token) => int.parse(token, radix: 16)).toList();
    if (tokens.first.length == 3 && bytes.length > 1) {
      bytes = bytes.sublist(1);
    }
    if (bytes.isEmpty) return null;

    final pci = bytes.first;
    switch ((pci >> 4) & 0x0F) {
      case 0x0:
        final length = pci & 0x0F;
        if (length > bytes.length - 1) {
          reset();
          return null;
        }
        final payload = bytes.sublist(1, 1 + length);
        reset();
        return payload;
      case 0x1:
        if (bytes.length < 2) {
          reset();
          return null;
        }
        final length = ((pci & 0x0F) << 8) | bytes[1];
        if (length <= 6 || length > _maxPayloadLength) {
          reset();
          return null;
        }
        _expectedLength = length;
        _nextSequence = 1;
        _buffer
          ..clear()
          ..addAll(bytes.skip(2));
        return _takeCompletePayload();
      case 0x2:
        if (_expectedLength == null || bytes.length < 2) {
          reset();
          return null;
        }
        final sequence = pci & 0x0F;
        if (sequence != _nextSequence) {
          reset();
          return null;
        }
        _nextSequence = (_nextSequence + 1) & 0x0F;
        _buffer.addAll(bytes.skip(1));
        return _takeCompletePayload();
      default:
        return null;
    }
  }

  List<int>? _takeCompletePayload() {
    final expectedLength = _expectedLength;
    if (expectedLength == null || _buffer.length < expectedLength) return null;

    final payload = List<int>.unmodifiable(_buffer.take(expectedLength));
    reset();
    return payload;
  }
}
