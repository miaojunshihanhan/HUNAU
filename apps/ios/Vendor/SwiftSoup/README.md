# SwiftSoup 2.8.8

The HUNAU app uses this local Swift package to parse campus HTML without downloading dependencies during an Xcode build.

The Swift sources and [MIT license](LICENSE) come from [scinfu/SwiftSoup 2.8.8](https://github.com/scinfu/SwiftSoup/tree/aa85ee96017a730031bafe411cde24a08a17a9c9). The local manifest declares only the library target. Upstream tests, examples and the empty umbrella header are omitted.

When updating, replace the full set of Swift files in `Sources` and the license together, then check the upstream manifest for changes to platform support, resources or dependencies. Keep the package in `apps/ios/Vendor/SwiftSoup` so the Xcode project can resolve its relative path.
