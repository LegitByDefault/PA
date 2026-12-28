using System.Text.Json;

namespace MyMedia.Windows.Services;

public sealed class AppSettings
{
    public List<string> LibraryFolders { get; set; } = [];
    public HashSet<string> Favorites { get; set; } = new(StringComparer.OrdinalIgnoreCase);
    public bool PressAndPreviewEnabled { get; set; } = true;
    public bool LanSyncEnabled { get; set; }
    public bool BluetoothTransferEnabled { get; set; }
}

public sealed class SettingsService
{
    private readonly string _path = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Ragnarok", "MyMedia", "settings.json");

    public AppSettings Load()
    {
        try
        {
            if (File.Exists(_path))
                return JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(_path)) ?? new AppSettings();
        }
        catch { /* use safe defaults if settings are damaged */ }
        return new AppSettings();
    }

    public void Save(AppSettings settings)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
        var temp = _path + ".tmp";
        File.WriteAllText(temp, JsonSerializer.Serialize(settings, new JsonSerializerOptions { WriteIndented = true }));
        File.Move(temp, _path, true);
    }
}