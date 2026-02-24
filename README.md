npx# Sawa Fleet Map

A React Native module for fleet map clustering with Google Maps integration.

## Features

- Native Google Maps integration
- Fleet vehicle clustering
- Custom map styling
- Config plugin for easy API key setup

## Installation

```bash
npm install sawa-fleet-map
```

## Configuration

This module includes a config plugin that automatically configures Google Maps API keys for both Android and iOS platforms.

### Using the Config Plugin

1. Add the plugin to your `app.json` or `app.config.js`:

```json
{
  "expo": {
    "plugins": [["sawa-fleet-map", { "apiKey": "YOUR_GOOGLE_MAPS_API_KEY" }]]
  }
}
```

2. Replace `YOUR_GOOGLE_MAPS_API_KEY` with your actual Google Maps API key.

3. Run prebuild to apply the configuration:

```bash
npx expo prebuild --clean
```

### What the Plugin Does

The config plugin automatically:

- **Android**: Adds the API key to `AndroidManifest.xml` as metadata with key `com.google.android.geo.API_KEY`
- **iOS**: Adds the API key to `Info.plist` with key `GMSApiKey`

### Manual Configuration (Alternative)

If you prefer to configure the API keys manually:

#### Android

Add to `android/app/src/main/AndroidManifest.xml` inside the `<application>` tag:

```xml
<meta-data
  android:name="com.google.android.geo.API_KEY"
  android:value="YOUR_GOOGLE_MAPS_API_KEY" />
```

#### iOS

Add to `ios/YourApp/Info.plist`:

```xml
<key>GMSApiKey</key>
<string>YOUR_GOOGLE_MAPS_API_KEY</string>
```

## Usage

```typescript
import { getApiKey } from "sawa-fleet-map";

// Get the configured Google Maps API key
const apiKey = getApiKey();
console.log("Google Maps API Key:", apiKey);
```

## Development

### Building the Plugin

```bash
# Build the plugin TypeScript files
npm run build:plugin

# Or build once
npx tsc --project plugin/tsconfig.json
```

### Testing

```bash
# Run the example app
cd example
npx expo run:ios
# or
npx expo run:android
```

## API Reference

### `getApiKey(): string`

Returns the Google Maps API key configured for the current platform.

- **Returns**: The API key string configured via the config plugin or manual setup
- **Platforms**: iOS, Android

## License

MIT
