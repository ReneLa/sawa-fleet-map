"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
const config_plugins_1 = require("expo/config-plugins");
const withGoogleMapsApiKey = (config, { apiKey }) => {
    // Add API key to iOS Info.plist
    config = (0, config_plugins_1.withInfoPlist)(config, (config) => {
        config.modResults["GMSApiKey"] = apiKey;
        return config;
    });
    // Add API key to Android AndroidManifest.xml
    config = (0, config_plugins_1.withAndroidManifest)(config, (config) => {
        const mainApplication = config_plugins_1.AndroidConfig.Manifest.getMainApplicationOrThrow(config.modResults);
        config_plugins_1.AndroidConfig.Manifest.addMetaDataItemToMainApplication(mainApplication, "com.google.android.geo.API_KEY", apiKey);
        return config;
    });
    return config;
};
exports.default = withGoogleMapsApiKey;
