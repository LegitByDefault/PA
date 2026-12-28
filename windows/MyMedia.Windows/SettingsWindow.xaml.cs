using System.Windows;
using MyMedia.Windows.Services;

namespace MyMedia.Windows;

public partial class SettingsWindow : Window
{
    private readonly AppSettings _settings;
    private readonly SettingsService _service;

    public SettingsWindow(AppSettings settings, SettingsService service)
    {
        InitializeComponent();
        _settings = settings;
        _service = service;
        RefreshFolders();
    }

    private void RefreshFolders()
    {
        FolderList.ItemsSource = null;
        FolderList.ItemsSource = _settings.LibraryFolders;
    }

    private void AddFolder_Click(object sender, RoutedEventArgs e)
    {
        var picker = new Microsoft.Win32.OpenFolderDialog { Title = "Choose a media folder", Multiselect = false };
        if (picker.ShowDialog(this) != true) return;
        if (!_settings.LibraryFolders.Contains(picker.FolderName, StringComparer.OrdinalIgnoreCase))
        {
            _settings.LibraryFolders.Add(picker.FolderName);
            _service.Save(_settings);
            RefreshFolders();
        }
    }

    private void RemoveFolder_Click(object sender, RoutedEventArgs e)
    {
        if (FolderList.SelectedItem is not string folder) return;
        _settings.LibraryFolders.Remove(folder);
        _service.Save(_settings);
        RefreshFolders();
    }

    private void Close_Click(object sender, RoutedEventArgs e) => Close();
}