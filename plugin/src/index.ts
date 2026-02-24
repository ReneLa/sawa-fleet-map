import {
  withInfoPlist,
  withAndroidManifest,
  AndroidConfig,
  ConfigPlugin
} from "expo/config-plugins";

const withGoogleMapsApiKey: ConfigPlugin<{ apiKey: string }> = (
  config,
  { apiKey }
) => {
  // Add API key to iOS Info.plist
  config = withInfoPlist(config, (config) => {
    config.modResults["GMSApiKey"] = apiKey;
    return config;
  });

  // Add API key to Android AndroidManifest.xml
  config = withAndroidManifest(config, (config) => {
    const mainApplication = AndroidConfig.Manifest.getMainApplicationOrThrow(
      config.modResults
    );

    AndroidConfig.Manifest.addMetaDataItemToMainApplication(
      mainApplication,
      "com.google.android.geo.API_KEY",
      apiKey
    );
    return config;
  });

  return config;
};

export default withGoogleMapsApiKey;
