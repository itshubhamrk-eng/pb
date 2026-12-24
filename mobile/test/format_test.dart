import 'package:flutter_test/flutter_test.dart';
import 'package:staffbook/theme/format.dart';

void main() {
  test('rupees use Indian digit grouping', () {
    expect(formatRupees(125000), '₹1,25,000');
    expect(formatRupees(0), '₹0');
    expect(formatRupees(999), '₹999');
    expect(formatRupees(12345678), '₹1,23,45,678');
    expect(formatRupees(-1500), '-₹1,500');
  });

  test('rupees round half up to whole rupees and never show minus zero', () {
    expect(formatRupees(1499.5), '₹1,500');
    expect(formatRupees(1499.49), '₹1,499');
    expect(formatRupees(-0.4), '₹0');
  });

  test('dates read as day, short month, year', () {
    expect(formatDate(DateTime(2026, 12, 23)), '23 Dec 2026');
    expect(formatDate(DateTime(2027, 1, 5)), '5 Jan 2027');
  });
}
