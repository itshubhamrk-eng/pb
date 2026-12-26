class Business {
  const Business({
    required this.tenantId,
    required this.name,
    required this.role,
  });

  factory Business.fromJson(Map<String, dynamic> json) => Business(
    tenantId: json['tenantId'] as int,
    name: json['name'] as String,
    role: json['role'] as String,
  );

  final int tenantId;
  final String name;

  /// OWNER, MANAGER or STAFF.
  final String role;

  Map<String, dynamic> toJson() => {
    'tenantId': tenantId,
    'name': name,
    'role': role,
  };
}

/// Who is logged in on this phone, and where they are working.
class Session {
  const Session({
    required this.userName,
    required this.mobile,
    required this.superAdmin,
    required this.businesses,
    this.current,
    this.superAdminContext = false,
  });

  /// From the server's `{user, superAdmin, businesses}`, with no business chosen.
  factory Session.fromJson(Map<String, dynamic> json) {
    final user = json['user'] as Map<String, dynamic>;
    return Session(
      userName: user['name'] as String,
      mobile: user['mobile'] as String,
      superAdmin: json['superAdmin'] as bool,
      businesses: [
        for (final b in json['businesses'] as List)
          Business.fromJson(b as Map<String, dynamic>),
      ],
    );
  }

  final String userName;
  final String mobile;
  final bool superAdmin;
  final List<Business> businesses;

  /// The chosen business; null before one is chosen, and in the super admin context.
  final Business? current;
  final bool superAdminContext;

  /// The shape [Session.fromJson] reads; the chosen business is not part of it.
  Map<String, dynamic> toJson() => {
    'user': {'name': userName, 'mobile': mobile},
    'superAdmin': superAdmin,
    'businesses': [for (final b in businesses) b.toJson()],
  };

  Session withContext(Business? current, {required bool superAdminContext}) =>
      Session(
        userName: userName,
        mobile: mobile,
        superAdmin: superAdmin,
        businesses: businesses,
        current: current,
        superAdminContext: superAdminContext,
      );

  /// After the server refused this business, or with null the super admin context.
  Session without(int? tenantId) => Session(
    userName: userName,
    mobile: mobile,
    superAdmin: tenantId != null && superAdmin,
    businesses: [
      for (final b in businesses)
        if (b.tenantId != tenantId) b,
    ],
    current: current?.tenantId == tenantId ? null : current,
    superAdminContext: tenantId != null && superAdminContext,
  );
}
