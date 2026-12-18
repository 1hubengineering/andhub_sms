import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/owner.g.dart',
    kotlinOut:
        'android/app/src/main/kotlin/org/andhub/feasibility/interop/Owner.g.kt',
    kotlinOptions: KotlinOptions(package: 'org.andhub.feasibility.interop'),
  ),
)
class LabCapability {
  LabCapability({required this.source, required this.synthetic});

  String source;
  bool synthetic;
}

@HostApi()
abstract class LabOwnerApi {
  LabCapability inspect(bool simulateDenied);
  void closeOwnerScreen();
}

@FlutterApi()
abstract class LabOwnerEvents {
  @asyncCallback
  void observed(LabCapability capability);
}
