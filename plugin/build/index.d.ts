import { ConfigPlugin } from "expo/config-plugins";
declare const withGoogleMapsApiKey: ConfigPlugin<{
    apiKey: string;
}>;
export default withGoogleMapsApiKey;
