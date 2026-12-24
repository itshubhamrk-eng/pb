import 'package:intl/intl.dart';

final _rupees = NumberFormat.currency(
  locale: 'en_IN',
  symbol: '₹',
  decimalDigits: 0,
);

// English month names whatever the device language is.
final _date = DateFormat('d MMM yyyy', 'en_US');

/// Whole rupees with Indian digit grouping, for example `₹1,25,000`.
/// Halves round away from zero.
String formatRupees(num amount) => _rupees.format(amount.round());

/// For example `23 Dec 2026`.
String formatDate(DateTime d) => _date.format(d);
