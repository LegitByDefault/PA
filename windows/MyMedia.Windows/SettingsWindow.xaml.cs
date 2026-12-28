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
        using var picker = new System.Windows.Forms.FolderBrowserDialog { Description = "Choose a media folder", UseDescriptionForTitle = true };
        if (picker.ShowDialog() != System.Windows.Forms.DialogResult.OK) return;
        if (!_settings.LibraryFolders.Contains(picker.SelectedPath, StringComparer.OrdinalIgnoreCase))
        {
            _settings.LibraryFolders.Add(picker.SelectedPath);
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